package com.example.config;

import com.example.repository.IdempotencyKeyRepository;
import com.example.repository.RefreshTokenRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.temporal.ChronoUnit;

@Component
@ConditionalOnProperty(name = "app.scheduling.enabled", havingValue = "true", matchIfMissing = true)
public class IdempotencyKeyCleanupTask {

    @Autowired
    private IdempotencyKeyRepository idempotencyKeyRepository;

    @Autowired
    private RefreshTokenRepository refreshTokenRepository;

    // Runs every hour and deletes keys older than 48 hours (no replay/duplicate risk remains)
    @Scheduled(cron = "0 0 * * * *")
    @Transactional
    public void purgeOldKeys() {
        Instant cutoff = Instant.now().minus(48, ChronoUnit.HOURS);
        idempotencyKeyRepository.deleteByCreatedAtBefore(cutoff);
    }

    // Devices that never come back would otherwise leave their session behind forever.
    @Scheduled(cron = "0 0 * * * *")
    @Transactional
    public void purgeExpiredSessions() {
        refreshTokenRepository.deleteByExpiryDateBefore(Instant.now());
    }
}