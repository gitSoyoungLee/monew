package com.codeit.team2.monew.module.domain.notification.sse;

import com.codeit.team2.monew.module.domain.notification.exception.SseConnectionLimitException;
import com.codeit.team2.monew.module.domain.notification.sse.SseEmitterRegistry.Connection;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.annotation.PreDestroy;
import java.io.IOException;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadLocalRandom;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter.SseEventBuilder;

/**
 * SSE 연결을 만들고, 보내고, 정리한다. ("교환원")
 * <ul>
 *   <li>연결이 끝나는 세 경우(완료/타임아웃/에러) 모두 저장소에서 지운다. (메모리 누수 방지)</li>
 *   <li>전송은 별도 스레드 풀(sseSendExecutor)에서 한다. 느린 클라이언트가 알림 생성 스레드를 막지 않게.</li>
 *   <li>전송에 실패한 연결은 바로 정리한다. 놓친 알림은 클라이언트가 재연결 시 목록 API로 따라잡는다.</li>
 * </ul>
 */
@Slf4j
@Component
public class SseConnectionManager {

    public static final String CONNECT_EVENT = "connect";
    public static final String NOTIFICATION_EVENT = "notification";

    private final SseEmitterRegistry registry;
    private final SseProperties props;
    private final Executor sendExecutor;
    private final Counter sendFailures;
    private final Counter sendDropped;

    public SseConnectionManager(SseEmitterRegistry registry, SseProperties props,
        @Qualifier("sseSendExecutor") Executor sendExecutor, MeterRegistry meterRegistry) {
        this.registry = registry;
        this.props = props;
        this.sendExecutor = sendExecutor;
        Gauge.builder("notification.sse.connections", registry, SseEmitterRegistry::size)
            .description("현재 SSE 연결 수").register(meterRegistry);
        this.sendFailures = Counter.builder("notification.sse.send.failures")
            .description("끊긴 연결 등으로 실패한 전송 수").register(meterRegistry);
        this.sendDropped = Counter.builder("notification.sse.send.dropped")
            .description("전송 스레드 풀이 가득 차 버린 전송 수").register(meterRegistry);
    }

    public SseEmitter connect(UUID userId) {
        if (registry.size() >= props.maxTotal()) {
            throw new SseConnectionLimitException(props.maxTotal());
        }
        SseEmitter emitter = new SseEmitter(props.timeout().toMillis());
        String emitterId = UUID.randomUUID().toString();

        emitter.onCompletion(() -> registry.remove(userId, emitterId));
        emitter.onTimeout(emitter::complete);
        emitter.onError(e -> registry.remove(userId, emitterId));

        registry.add(userId, new Connection(emitterId, emitter, Instant.now()), props.maxPerUser())
            .ifPresent(oldest -> oldest.emitter().complete());

        // 연결 직후 첫 이벤트를 바로 보낸다. (아무것도 안 보내면 타임아웃 시 503, 일부 프록시는 버퍼링)
        long reconnect = ThreadLocalRandom.current()
            .nextLong(props.reconnectMinMs(), props.reconnectMaxMs() + 1);
        sendNow(userId, emitterId, emitter, SseEmitter.event()
            .name(CONNECT_EVENT)
            .reconnectTime(reconnect)
            .data(Map.of("connectedAt", Instant.now().toString())));
        log.debug("[SSE] connected userId={}, emitterId={}, total={}", userId, emitterId,
            registry.size());
        return emitter;
    }

    public boolean isConnected(UUID userId) {
        return registry.contains(userId);
    }

    /**
     * 이 서버에 연결된 사용자의 모든 연결(탭)로 보낸다. 연결이 없으면 아무것도 하지 않는다.
     */
    public void send(UUID userId, String eventName, String eventId, Object data) {
        for (Connection c : registry.get(userId)) {
            try {
                sendExecutor.execute(() -> sendNow(userId, c.emitterId(), c.emitter(),
                    SseEmitter.event().name(eventName).id(eventId).data(data)));
            } catch (RejectedExecutionException e) {
                sendDropped.increment();
            }
        }
    }

    @Scheduled(fixedRateString = "${monew.sse.heartbeat-interval:25s}")
    public void heartbeat() {
        for (Map.Entry<UUID, Connection> entry : registry.all()) {
            Connection c = entry.getValue();
            try {
                sendExecutor.execute(() -> sendNow(entry.getKey(), c.emitterId(), c.emitter(),
                    SseEmitter.event().comment("ping")));
            } catch (RejectedExecutionException e) {
                sendDropped.increment();
            }
        }
    }

    @PreDestroy
    public void shutdown() {
        // 종료할 때 모든 연결을 닫는다. (graceful shutdown 이 SSE 연결 때문에 지연되지 않게)
        registry.all().forEach(entry -> {
            registry.remove(entry.getKey(), entry.getValue().emitterId());
            entry.getValue().emitter().complete();
        });
    }

    private void sendNow(UUID userId, String emitterId, SseEmitter emitter, SseEventBuilder event) {
        try {
            emitter.send(event);
        } catch (IOException | IllegalStateException e) {
            sendFailures.increment();
            registry.remove(userId, emitterId);
            try {
                emitter.completeWithError(e);
            } catch (IllegalStateException ignored) {
                // 이미 완료된 연결
            }
        }
    }
}
