package com.projecta.orderservice.auth;

import java.time.Instant;
import java.util.Optional;

import jakarta.persistence.LockModeType;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface RefreshTokenRepository extends JpaRepository<RefreshToken, Long> {

    /**
     * PESSIMISTIC_WRITE = "SELECT ... FOR UPDATE": the row is locked until our
     * transaction ends. If the same token arrives twice at the same moment,
     * the second request waits, then sees it is already used.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<RefreshToken> findByTokenHash(String tokenHash);

    /** Ends every session of one owner, in a single UPDATE. */
    @Modifying
    @Query("update RefreshToken t set t.revokedAt = :now, t.revokeReason = :reason"
            + " where t.ownerId = :ownerId and t.revokedAt is null")
    int revokeAllForOwner(@Param("ownerId") Long ownerId, @Param("now") Instant now,
                          @Param("reason") RefreshToken.RevokeReason reason);

    long countByOwnerIdAndRevokedAtIsNull(Long ownerId);
}
