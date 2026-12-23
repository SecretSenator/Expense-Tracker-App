package com.aryan.expensetracker.domain.repository;

import com.aryan.expensetracker.domain.entity.IdempotencyRecord;
import java.time.Instant;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/**
 * Persistence gateway for MySQL-backed {@link IdempotencyRecord} snapshots.
 */
public interface IdempotencyRecordRepository extends JpaRepository<IdempotencyRecord, Long> {

    Optional<IdempotencyRecord> findByUserIdAndIdempotencyKey(Long userId, String idempotencyKey);

    @Modifying
    @Query("""
            DELETE FROM IdempotencyRecord r
            WHERE r.user.id = :userId
              AND r.idempotencyKey = :idempotencyKey
              AND r.expiresAt <= :now
            """)
    int deleteExpired(
            @Param("userId") Long userId,
            @Param("idempotencyKey") String idempotencyKey,
            @Param("now") Instant now);
}
