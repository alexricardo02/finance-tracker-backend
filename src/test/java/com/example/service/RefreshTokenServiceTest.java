package com.example.service;

import com.example.exceptions.InvalidCredentialsException;
import com.example.exceptions.ResourceNotFoundException;
import com.example.models.RefreshToken;
import com.example.models.User;
import com.example.repository.RefreshTokenRepository;
import com.example.repository.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Date;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class RefreshTokenServiceTest {

    @Mock private RefreshTokenRepository refreshTokenRepository;
    @Mock private UserRepository userRepository;

    @InjectMocks private RefreshTokenService refreshTokenService;

    private User user;

    @BeforeEach
    void setUp() {
        user = new User("john", "john@test.com", "hash", new Date());
        user.setUser_id(1);
    }

    private RefreshToken session(String token, String previousToken, Instant rotatedAt) {
        RefreshToken session = new RefreshToken();
        session.setId(5);
        session.setUser(user);
        session.setToken(token);
        session.setPreviousToken(previousToken);
        session.setRotatedAt(rotatedAt);
        session.setExpiryDate(Instant.now().plusSeconds(3600));
        return session;
    }

    @Test
    void createRefreshToken_noExistingToken_createsNewOne() {
        when(userRepository.findById(1)).thenReturn(Optional.of(user));
        when(refreshTokenRepository.save(any(RefreshToken.class))).thenAnswer(inv -> inv.getArgument(0));

        RefreshToken result = refreshTokenService.createRefreshToken(1);

        assertThat(result.getUser()).isEqualTo(user);
        assertThat(result.getToken()).isNotBlank();
        assertThat(result.getExpiryDate()).isAfter(Instant.now());
    }

    @Test
    void createRefreshToken_secondLogin_createsAnotherSession() {
        when(userRepository.findById(1)).thenReturn(Optional.of(user));
        when(refreshTokenRepository.save(any(RefreshToken.class))).thenAnswer(inv -> inv.getArgument(0));

        RefreshToken first = refreshTokenService.createRefreshToken(1);
        RefreshToken second = refreshTokenService.createRefreshToken(1);

        assertThat(second).isNotSameAs(first);
        assertThat(second.getId()).isNull();
        assertThat(second.getToken()).isNotEqualTo(first.getToken());
    }

    @Test
    void createRefreshToken_userNotFound_throwsResourceNotFoundException() {
        when(userRepository.findById(1)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> refreshTokenService.createRefreshToken(1))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void refresh_unknownToken_isRejected() {
        when(refreshTokenRepository.findByCurrentOrPreviousTokenForUpdate("abc")).thenReturn(Optional.empty());

        assertThatThrownBy(() -> refreshTokenService.refresh("abc")).isInstanceOf(InvalidCredentialsException.class);
    }

    @Test
    void refresh_currentToken_rotatesAndRemembersTheOldOne() {
        RefreshToken session = session("current", "older", Instant.now().minusSeconds(900));
        Instant oldExpiry = session.getExpiryDate();
        when(refreshTokenRepository.findByCurrentOrPreviousTokenForUpdate("current")).thenReturn(Optional.of(session));

        RefreshToken result = refreshTokenService.refresh("current");

        assertThat(result.getToken()).isNotIn("current", "older");
        assertThat(result.getPreviousToken()).isEqualTo("current");
        assertThat(result.getRotatedAt()).isCloseTo(Instant.now(), within(5, ChronoUnit.SECONDS));
        assertThat(result.getExpiryDate()).isAfter(oldExpiry);
        verify(refreshTokenRepository, never()).delete(any());
    }

    @Test
    void refresh_previousTokenInsideTheGraceWindow_returnsTheSessionUnchanged() {
        Instant rotatedAt = Instant.now().minusSeconds(20);
        RefreshToken session = session("current", "previous", rotatedAt);
        when(refreshTokenRepository.findByCurrentOrPreviousTokenForUpdate("previous")).thenReturn(Optional.of(session));

        RefreshToken result = refreshTokenService.refresh("previous");

        assertThat(result.getToken()).isEqualTo("current");
        assertThat(result.getRotatedAt()).isEqualTo(rotatedAt);
        verify(refreshTokenRepository, never()).delete(any());
    }

    @Test
    void refresh_previousTokenAfterTheGraceWindow_deletesTheSessionAndIsRejected() {
        RefreshToken session = session("current", "previous", Instant.now().minusSeconds(31));
        when(refreshTokenRepository.findByCurrentOrPreviousTokenForUpdate("previous")).thenReturn(Optional.of(session));

        assertThatThrownBy(() -> refreshTokenService.refresh("previous")).isInstanceOf(InvalidCredentialsException.class);

        verify(refreshTokenRepository).delete(session);
    }

    @ParameterizedTest
    @ValueSource(strings = {"current", "previous"})
    void refresh_expiredSession_isDeletedAndRejected(String token) {
        RefreshToken session = session("current", "previous", Instant.now());
        session.setExpiryDate(Instant.now().minusSeconds(1));
        when(refreshTokenRepository.findByCurrentOrPreviousTokenForUpdate(token)).thenReturn(Optional.of(session));

        assertThatThrownBy(() -> refreshTokenService.refresh(token)).isInstanceOf(InvalidCredentialsException.class);

        verify(refreshTokenRepository).delete(session);
    }

    @Test
    void deleteByToken_delegatesToRepository() {
        refreshTokenService.deleteByToken("abc");

        verify(refreshTokenRepository).deleteByToken("abc");
    }
}