package com.codeit.team2.monew.module.domain.notification.sse;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/**
 * 어떤 사용자가 어떤 SSE 연결을 가지고 있는지 기록하는 저장소 ("전화번호부").
 * 사용자 한 명이 탭을 여러 개 열 수 있으므로 userId -> (emitterId -> 연결) 구조로 둔다.
 */
@Component
public class SseEmitterRegistry {

    private final Map<UUID, Map<String, Connection>> connections = new ConcurrentHashMap<>();
    private final AtomicInteger total = new AtomicInteger();

    public record Connection(String emitterId, SseEmitter emitter, Instant connectedAt) {

    }

    /**
     * 연결을 등록한다. 사용자당 상한을 넘으면 가장 오래된 연결을 돌려준다. (호출 측에서 닫는다)
     */
    public Optional<Connection> add(UUID userId, Connection connection, int maxPerUser) {
        Connection[] evicted = new Connection[1];
        connections.compute(userId, (id, userConnections) -> {
            Map<String, Connection> map =
                userConnections == null ? new ConcurrentHashMap<>() : userConnections;
            if (map.size() >= maxPerUser) {
                map.values().stream()
                    .min(Comparator.comparing(Connection::connectedAt))
                    .ifPresent(oldest -> {
                        map.remove(oldest.emitterId());
                        total.decrementAndGet();
                        evicted[0] = oldest;
                    });
            }
            map.put(connection.emitterId(), connection);
            total.incrementAndGet();
            return map;
        });
        return Optional.ofNullable(evicted[0]);
    }

    public void remove(UUID userId, String emitterId) {
        connections.computeIfPresent(userId, (id, map) -> {
            if (map.remove(emitterId) != null) {
                total.decrementAndGet();
            }
            return map.isEmpty() ? null : map;
        });
    }

    public List<Connection> get(UUID userId) {
        Map<String, Connection> map = connections.get(userId);
        return map == null ? List.of() : List.copyOf(map.values());
    }

    public boolean contains(UUID userId) {
        return connections.containsKey(userId);
    }

    /**
     * (userId, 연결) 전체 스냅샷. 하트비트와 종료 처리에 쓴다.
     */
    public List<Map.Entry<UUID, Connection>> all() {
        List<Map.Entry<UUID, Connection>> result = new ArrayList<>(total.get());
        connections.forEach((userId, map) ->
            map.values().forEach(c -> result.add(Map.entry(userId, c))));
        return result;
    }

    public int size() {
        return total.get();
    }
}
