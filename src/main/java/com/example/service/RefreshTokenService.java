package com.example.service;

import com.example.exceptions.InvalidCredentialsException;
import com.example.exceptions.ResourceNotFoundException;
import com.example.models.RefreshToken;
import com.example.models.User;
import com.example.repository.RefreshTokenRepository;
import com.example.repository.UserRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.UUID;

@Service
public class RefreshTokenService {

    private static final Logger log = LoggerFactory.getLogger(RefreshTokenService.class);

	@Autowired
    private RefreshTokenRepository refreshTokenRepository;

    @Autowired
    private UserRepository userRepository;

    // Refresh token lifetime: 7 days, in milliseconds
    private final Long refreshTokenDurationMs = 604800000L;
    
    // How long a rotated token still works, for concurrent requests and for clients that never received the new cookie
    @Value("${app.refresh.grace-seconds:30}")
    private long graceSeconds = 30;

    @Transactional
    public RefreshToken createRefreshToken(int userId) {
        RefreshToken refreshToken = new RefreshToken();
        refreshToken.setUser(userRepository.findById(userId).orElseThrow(() -> new ResourceNotFoundException("User not found")));
        refreshToken.setToken(UUID.randomUUID().toString());
        refreshToken.setExpiryDate(Instant.now().plusMillis(refreshTokenDurationMs));

        return refreshTokenRepository.save(refreshToken);
    }

    // The rejection must not roll back the deletion of the session it reports.
    @Transactional(noRollbackFor = InvalidCredentialsException.class)
    public RefreshToken refresh(String token) {
        RefreshToken session = refreshTokenRepository.findByCurrentOrPreviousTokenForUpdate(token)
                .orElseThrow(() -> new InvalidCredentialsException("Invalid refresh token"));
        Instant now = Instant.now();

        if (session.getExpiryDate().isBefore(now)) {
            refreshTokenRepository.delete(session);
            throw new InvalidCredentialsException("Refresh token expired, please log in again");
        }

        if (!token.equals(session.getToken())) {
            if (now.isAfter(session.getRotatedAt().plusSeconds(graceSeconds))) {
                log.warn("Rotated refresh token reused after the grace window; ending session {}", session.getId());
                refreshTokenRepository.delete(session);
                throw new InvalidCredentialsException("Invalid refresh token");
            }
            return session;
        }

        session.setPreviousToken(token);
        session.setToken(UUID.randomUUID().toString());
        session.setRotatedAt(now);
        session.setExpiryDate(now.plusMillis(refreshTokenDurationMs));
        return session;
    }

    @Transactional
    public void deleteByToken(String token) {
        refreshTokenRepository.deleteByToken(token);
    }
}
