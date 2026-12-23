package com.example.integration;

import com.example.config.IdempotencyKeyCleanupTask;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.config.AutowireCapableBeanFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

class SessionIT extends AbstractApiIntegrationTest {

    // Below the 20-per-minute refresh bucket, so none of them is throttled.
    private static final int CONCURRENT_REFRESHES = 12;

    @Autowired private AutowireCapableBeanFactory beanFactory;
    @Autowired private TransactionTemplate transactions;

    private String startSession(ApiUser user) {
        ResponseEntity<String> response = login(user.username(), PASSWORD);
        assertThat(response.getStatusCode().value()).isEqualTo(200);
        return cookieValue(response, "refresh_token");
    }

    private ResponseEntity<String> refresh(String refreshToken) {
        return call(HttpMethod.POST, "/api/users/refresh", null, null,
                Map.of(HttpHeaders.COOKIE, "refresh_token=" + refreshToken));
    }

    private String refreshedToken(String refreshToken) {
        ResponseEntity<String> response = refresh(refreshToken);
        assertThat(response.getStatusCode().value()).as(response.getBody()).isEqualTo(200);
        return cookieValue(response, "refresh_token");
    }

    private void logout(String refreshToken) {
        ResponseEntity<String> response = call(HttpMethod.POST, "/api/users/logout", null, null,
                Map.of(HttpHeaders.COOKIE, "refresh_token=" + refreshToken));
        assertThat(response.getStatusCode().value()).isEqualTo(204);
    }

    private int sessionsOf(ApiUser user) {
        return jdbc.queryForObject("SELECT count(*) FROM refresh_tokens WHERE user_id = ?", Integer.class, user.id());
    }

    private void moveRotationIntoThePast(ApiUser user, int seconds) {
        jdbc.update("UPDATE refresh_tokens SET rotated_at = now() - make_interval(secs => ?) WHERE user_id = ?",
                seconds, user.id());
    }

    @Test
    void login_onASecondDevice_keepsTheFirstSession() {
        ApiUser user = newUser();
        String laptop = startSession(user);
        String phone = startSession(user);

        assertThat(sessionsOf(user)).isEqualTo(2);
        assertThat(refreshedToken(laptop)).isNotEqualTo(laptop);
        assertThat(refreshedToken(phone)).isNotEqualTo(phone);
    }

    @Test
    void refresh_previousTokenInsideTheGraceWindow_returnsTheCurrentTokenWithoutRotating() {
        ApiUser user = newUser();
        String first = startSession(user);
        String second = refreshedToken(first);
        moveRotationIntoThePast(user, 20);

        ResponseEntity<String> repeated = refresh(first);

        assertThat(repeated.getStatusCode().value()).isEqualTo(200);
        assertThat(cookieValue(repeated, "refresh_token")).isEqualTo(second);
        assertThat(call(HttpMethod.GET, "/api/settings", null, null,
                Map.of(HttpHeaders.COOKIE, "auth_token=" + cookieValue(repeated, "auth_token"))).getStatusCode().value())
                .isEqualTo(200);
        // The repeat must not restart the window, or a stolen token could be kept alive forever.
        moveRotationIntoThePast(user, 31);
        assertErrorShape(refresh(first), 401);
    }

    @Test
    void refresh_previousTokenAfterTheGraceWindow_endsOnlyThatSession() {
        ApiUser user = newUser();
        String stolen = startSession(user);
        String current = refreshedToken(stolen);
        moveRotationIntoThePast(user, 31);
        String otherDevice = startSession(user);

        assertErrorShape(refresh(stolen), 401);

        assertThat(sessionsOf(user)).isEqualTo(1);
        assertErrorShape(refresh(current), 401);
        assertThat(refreshedToken(otherDevice)).isNotEqualTo(otherDevice);
    }

    @Test
    void refresh_concurrentRequestsWithTheSameToken_allReceiveTheSameNewToken() throws Exception {
        ApiUser user = newUser();
        String original = startSession(user);
        ExecutorService pool = Executors.newFixedThreadPool(CONCURRENT_REFRESHES);
        try {
            CountDownLatch start = new CountDownLatch(1);
            List<Future<ResponseEntity<String>>> pending = new ArrayList<>();
            for (int i = 0; i < CONCURRENT_REFRESHES; i++) {
                pending.add(pool.submit(() -> {
                    start.await();
                    return refresh(original);
                }));
            }
            start.countDown();

            List<String> tokens = new ArrayList<>();
            for (Future<ResponseEntity<String>> request : pending) {
                ResponseEntity<String> response = request.get(30, TimeUnit.SECONDS);
                assertThat(response.getStatusCode().value()).as(response.getBody()).isEqualTo(200);
                tokens.add(cookieValue(response, "refresh_token"));
            }

            assertThat(tokens).doesNotContain(original);
            assertThat(tokens.stream().distinct()).hasSize(1);
            assertThat(jdbc.queryForList("SELECT token FROM refresh_tokens WHERE user_id = ?", String.class, user.id()))
                    .containsExactly(tokens.get(0));
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void logout_endsOnlyItsOwnSession() {
        ApiUser user = newUser();
        String laptop = startSession(user);
        String phone = startSession(user);

        logout(laptop);

        assertErrorShape(refresh(laptop), 401);
        assertThat(refreshedToken(phone)).isNotEqualTo(phone);
    }

    @Test
    void logout_withThePreviousToken_endsThatSession() {
        ApiUser user = newUser();
        String first = startSession(user);
        String second = refreshedToken(first);
        String otherDevice = startSession(user);

        logout(first);

        assertErrorShape(refresh(second), 401);
        assertThat(refreshedToken(otherDevice)).isNotEqualTo(otherDevice);
    }

    @Test
    void resetPassword_endsEverySession() {
        ApiUser user = newUser();
        String laptop = startSession(user);
        String phone = startSession(user);
        call(HttpMethod.POST, "/api/users/forgot-password", null, Map.of("email", user.email()));
        String resetToken = jdbc.queryForObject("SELECT token FROM password_reset_tokens WHERE user_id = ?",
                String.class, user.id());

        ResponseEntity<String> reset = call(HttpMethod.POST, "/api/users/reset-password", null,
                Map.of("token", resetToken, "newPassword", "NewPassw0rd"));

        assertThat(reset.getStatusCode().value()).isEqualTo(200);
        assertThat(sessionsOf(user)).isZero();
        assertErrorShape(refresh(laptop), 401);
        assertErrorShape(refresh(phone), 401);
    }

    @Test
    void deleteAccount_endsEverySession() {
        ApiUser user = newUser();
        String laptop = startSession(user);
        startSession(user);

        assertThat(call(HttpMethod.DELETE, "/api/users/me", user, Map.of("password", PASSWORD)).getStatusCode().value())
                .isEqualTo(204);

        assertThat(sessionsOf(user)).isZero();
        assertErrorShape(refresh(laptop), 401);
    }

    // Scheduling is off in ITs, so the task is not a bean here and is built by hand.
    @Test
    void cleanup_removesOnlyExpiredSessions() {
        ApiUser user = newUser();
        String expired = startSession(user);
        String active = startSession(user);
        jdbc.update("UPDATE refresh_tokens SET expiry_date = now() - interval '1 minute' WHERE token = ?", expired);
        IdempotencyKeyCleanupTask cleanup = new IdempotencyKeyCleanupTask();
        beanFactory.autowireBean(cleanup);

        transactions.executeWithoutResult(status -> cleanup.purgeExpiredSessions());

        assertThat(jdbc.queryForList("SELECT token FROM refresh_tokens WHERE user_id = ?", String.class, user.id()))
                .containsExactly(active);
    }
}
