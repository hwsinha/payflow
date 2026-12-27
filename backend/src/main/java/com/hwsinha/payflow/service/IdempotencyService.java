package com.hwsinha.payflow.service;

import com.hwsinha.payflow.dto.TransactionResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;
import tools.jackson.databind.ObjectMapper;

import java.time.Duration;
import java.util.Optional;

@Service
@RequiredArgsConstructor
public class IdempotencyService {

    private static final String LOCK_PREFIX = "idempotency:lock:";
    private static final Duration LOCK_TTL = Duration.ofSeconds(30);
    private static final String RESULT_PREFIX = "idempotency:result:";
    private static final Duration RESULT_TTL = Duration.ofHours(24);

    private final ObjectMapper objectMapper;
    private final StringRedisTemplate redisTemplate;

    public boolean acquireLock(String key) {
        Boolean acquire = redisTemplate.opsForValue().setIfAbsent(LOCK_PREFIX + key, "IN_PROGRESS", LOCK_TTL);
        return Boolean.TRUE.equals(acquire);
    }

    public void releaseLock(String key) {
        redisTemplate.delete(LOCK_PREFIX + key);
    }

    public Optional<TransactionResponse> getCachedResponse(String key) {
        String cachedResponse = redisTemplate.opsForValue().get(RESULT_PREFIX + key);
        if (cachedResponse == null) {
            return Optional.empty();
        }
        return Optional.of(objectMapper.readValue(cachedResponse, TransactionResponse.class));
    }

    public void saveResponse(String key, TransactionResponse response) {
        try {
            String responseJson = objectMapper.writeValueAsString(response);
            redisTemplate.opsForValue().set(RESULT_PREFIX + key, responseJson, RESULT_TTL);
        }
        finally {
            releaseLock(key);
        }
    }
}