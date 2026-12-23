package com.example.repository;

import com.example.models.RefreshToken;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import com.example.models.User;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import jakarta.persistence.LockModeType;

import java.time.Instant;
import java.util.Optional;

@Repository
public interface RefreshTokenRepository extends JpaRepository<RefreshToken, Integer>{
	
    Optional<RefreshToken> findByToken(String token);
    
    // A request that waited for the lock sees the row as the winner left it, where its own token is now the
    // previous one. Reading the session without the lock first would hide that behind the persistence context.
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT r FROM RefreshToken r WHERE r.token = :token OR r.previousToken = :token")
    Optional<RefreshToken> findByCurrentOrPreviousTokenForUpdate(@Param("token") String token);
    
    void deleteByUser(User user);
    
    @Modifying
    @Query("DELETE FROM RefreshToken r WHERE r.token = :token OR r.previousToken = :token")
    void deleteByToken(@Param("token") String token);

    @Modifying
    @Query("DELETE FROM RefreshToken r WHERE r.expiryDate < :cutoff")
    void deleteByExpiryDateBefore(@Param("cutoff") Instant cutoff);

}
