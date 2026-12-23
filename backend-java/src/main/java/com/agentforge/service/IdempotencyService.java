package com.agentforge.service;

import com.agentforge.entity.IdempotencyKey;
import com.agentforge.repository.IdempotencyKeyRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

@Service
public class IdempotencyService {

    private static final Logger log = LoggerFactory.getLogger(IdempotencyService.class);
    private static final Duration DEFAULT_TTL = Duration.ofHours(24);
    private static final int MAX_KEY_LENGTH = 128;

    private final IdempotencyKeyRepository repository;
    private final ObjectMapper objectMapper;

    public IdempotencyService(IdempotencyKeyRepository repository, ObjectMapper objectMapper) {
        this.repository = repository;
        this.objectMapper = objectMapper;
    }

    public record StoredResponse<T>(int status, T body) {
    }

    @Transactional(readOnly = true)
    public <T> Optional<StoredResponse<T>> find(String rawKey, UUID userId, String endpoint, Class<T> bodyType) {
        String key = normalizeKey(rawKey);
        if (key == null) {
            return Optional.empty();
        }
        return repository.findByKeyAndUserIdAndEndpointAndExpiresAtAfter(key, userId, endpoint, Instant.now())
                .flatMap(entry -> {
                    try {
                        T body = entry.getResponseBody() == null
                                ? null
                                : objectMapper.readValue(entry.getResponseBody(), bodyType);
                        return Optional.of(new StoredResponse<>(entry.getResponseStatus(), body));
                    } catch (Exception ex) {
                        log.warn("Failed to deserialize idempotent response for key={}: {}", key, ex.getMessage());
                        return Optional.empty();
                    }
                });
    }

    @Transactional
    public void store(String rawKey, UUID userId, String endpoint, int status, Object body) {
        String key = normalizeKey(rawKey);
        if (key == null) {
            return;
        }
        try {
            String json = body == null ? null : objectMapper.writeValueAsString(body);
            IdempotencyKey entity = new IdempotencyKey(
                    key,
                    userId,
                    endpoint,
                    status,
                    json,
                    Instant.now().plus(DEFAULT_TTL)
            );
            repository.save(entity);
        } catch (Exception ex) {
            log.warn("Failed to store idempotency key={}: {}", key, ex.getMessage());
        }
    }

    private static String normalizeKey(String rawKey) {
        if (!StringUtils.hasText(rawKey)) {
            return null;
        }
        String trimmed = rawKey.trim();
        return trimmed.length() > MAX_KEY_LENGTH ? trimmed.substring(0, MAX_KEY_LENGTH) : trimmed;
    }
}
