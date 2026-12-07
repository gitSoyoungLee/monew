package com.codeit.team2.monew.module.domain.notification.sse;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import com.codeit.team2.monew.module.domain.notification.exception.SseConnectionLimitException;
import com.codeit.team2.monew.module.domain.notification.sse.SseEmitterRegistry.Connection;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter.SseEventBuilder;

class SseConnectionManagerTest {

    private SseEmitterRegistry registry;
    private SseConnectionManager manager;

    @BeforeEach
    void setUp() {
        registry = new SseEmitterRegistry();
        SseProperties props = new SseProperties(Duration.ofMinutes(30), Duration.ofSeconds(25),
            2, 3, 1000, 5000);
        manager = new SseConnectionManager(registry, props, Runnable::run,
            new SimpleMeterRegistry());
    }

    @DisplayName("연결하면 저장소에 등록된다")
    @Test
    void connectRegisters() {
        UUID userId = UUID.randomUUID();

        SseEmitter emitter = manager.connect(userId);

        assertThat(emitter).isNotNull();
        assertThat(manager.isConnected(userId)).isTrue();
        assertThat(registry.size()).isEqualTo(1);
    }

    @DisplayName("서버 전체 최대 연결 수를 넘으면 새 연결을 거절한다")
    @Test
    void rejectWhenExceedMaxTotal() {
        manager.connect(UUID.randomUUID());
        manager.connect(UUID.randomUUID());
        manager.connect(UUID.randomUUID());

        assertThatThrownBy(() -> manager.connect(UUID.randomUUID()))
            .isInstanceOf(SseConnectionLimitException.class);
    }

    @DisplayName("연결된 모든 탭으로 전송한다")
    @Test
    void sendToAllConnectionsOfUser() throws IOException {
        UUID userId = UUID.randomUUID();
        SseEmitter tab1 = mock(SseEmitter.class);
        SseEmitter tab2 = mock(SseEmitter.class);
        registry.add(userId, new Connection("t1", tab1, Instant.now()), 5);
        registry.add(userId, new Connection("t2", tab2, Instant.now()), 5);

        manager.send(userId, SseConnectionManager.NOTIFICATION_EVENT, "id", "data");

        verify(tab1).send(any(SseEventBuilder.class));
        verify(tab2).send(any(SseEventBuilder.class));
    }

    @DisplayName("전송에 실패한 연결은 저장소에서 정리한다")
    @Test
    void removeBrokenConnection() throws IOException {
        UUID userId = UUID.randomUUID();
        SseEmitter broken = mock(SseEmitter.class);
        doThrow(new IOException("broken pipe")).when(broken).send(any(SseEventBuilder.class));
        registry.add(userId, new Connection("b", broken, Instant.now()), 5);

        manager.send(userId, SseConnectionManager.NOTIFICATION_EVENT, "id", "data");

        assertThat(manager.isConnected(userId)).isFalse();
        verify(broken).completeWithError(any());
    }

    @DisplayName("연결이 없는 사용자에게 보내면 아무 일도 일어나지 않는다")
    @Test
    void sendToDisconnectedUserIsNoop() {
        SseEmitter other = mock(SseEmitter.class);
        registry.add(UUID.randomUUID(), new Connection("o", other, Instant.now()), 5);

        manager.send(UUID.randomUUID(), SseConnectionManager.NOTIFICATION_EVENT, "id", "data");

        verify(other, never()).complete();
        assertThat(registry.size()).isEqualTo(1);
    }
}
