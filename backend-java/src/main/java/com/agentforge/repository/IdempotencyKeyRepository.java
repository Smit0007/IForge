package com.agentforge.repository;

import com.agentforge.entity.IdempotencyKey;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface IdempotencyKeyRepository extends JpaRepository<IdempotencyKey, String> {

    Optional<IdempotencyKey> findByKeyAndUserIdAndEndpointAndExpiresAtAfter(
            String key,
            UUID userId,
            String endpoint,
            Instant now
    );
}
