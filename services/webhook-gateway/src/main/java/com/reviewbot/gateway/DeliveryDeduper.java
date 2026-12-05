package com.reviewbot.gateway;

import com.reviewbot.common.config.ReviewBotProperties;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.time.Duration;

@Component
public class DeliveryDeduper {
    private final ReviewBotProperties properties;
    private final ObjectProvider<StringRedisTemplate> redis;

    public DeliveryDeduper(ReviewBotProperties properties, ObjectProvider<StringRedisTemplate> redis) {
        this.properties = properties;
        this.redis = redis;
    }

    public boolean alreadySeen(String key) {
        StringRedisTemplate template = template();
        if (template == null) {
            return false;
        }
        try {
            return Boolean.TRUE.equals(template.hasKey(key));
        } catch (RuntimeException ex) {
            return false;
        }
    }

    public void remember(String key) {
        StringRedisTemplate template = template();
        if (template == null) {
            return;
        }
        try {
            template.opsForValue().setIfAbsent(key, "1", Duration.ofHours(24));
        } catch (RuntimeException ignored) {
            // Redis is a cache. The database unique key is the source of truth.
        }
    }

    private StringRedisTemplate template() {
        if (!properties.getRedis().isEnabled()) {
            return null;
        }
        return redis.getIfAvailable();
    }
}
