package com.codeit.team2.monew.module.domain.notification.sse;

import static org.assertj.core.api.Assertions.assertThat;

import com.codeit.team2.monew.module.domain.notification.sse.SseEmitterRegistry.Connection;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

class SseEmitterRegistryTest {

    private final SseEmitterRegistry registry = new SseEmitterRegistry();

    private Connection connection(String id, Instant at) {
        return new Connection(id, new SseEmitter(), at);
    }

    @DisplayName("사용자 한 명이 여러 연결(탭)을 가질 수 있고, 제거하면 개수가 줄어든다")
    @Test
    void addAndRemove() {
        UUID userId = UUID.randomUUID();
        registry.add(userId, connection("a", Instant.now()), 5);
        registry.add(userId, connection("b", Instant.now()), 5);

        assertThat(registry.get(userId)).hasSize(2);
        assertThat(registry.size()).isEqualTo(2);
        assertThat(registry.contains(userId)).isTrue();

        registry.remove(userId, "a");
        registry.remove(userId, "b");

        assertThat(registry.contains(userId)).isFalse();
        assertThat(registry.size()).isZero();
    }

    @DisplayName("사용자당 최대 연결 수를 넘으면 가장 오래된 연결을 돌려주고 저장소에서 뺀다")
    @Test
    void evictOldestWhenExceedMaxPerUser() {
        UUID userId = UUID.randomUUID();
        Instant now = Instant.now();
        registry.add(userId, connection("old", now.minusSeconds(10)), 2);
        registry.add(userId, connection("mid", now.minusSeconds(5)), 2);

        Optional<Connection> evicted = registry.add(userId, connection("new", now), 2);

        assertThat(evicted).map(Connection::emitterId).contains("old");
        assertThat(registry.get(userId)).extracting(Connection::emitterId)
            .containsExactlyInAnyOrder("mid", "new");
        assertThat(registry.size()).isEqualTo(2);
    }

    @DisplayName("없는 연결을 제거해도 전체 개수가 틀어지지 않는다")
    @Test
    void removeUnknownIsNoop() {
        UUID userId = UUID.randomUUID();
        registry.add(userId, connection("a", Instant.now()), 5);

        registry.remove(userId, "unknown");
        registry.remove(UUID.randomUUID(), "a");

        assertThat(registry.size()).isEqualTo(1);
    }
}
