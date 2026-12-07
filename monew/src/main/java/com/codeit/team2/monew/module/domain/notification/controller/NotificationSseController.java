package com.codeit.team2.monew.module.domain.notification.controller;

import com.codeit.team2.monew.module.domain.notification.sse.SseConnectionManager;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletResponse;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

@RestController
@RequiredArgsConstructor
@RequestMapping("/api/notifications")
@Tag(name = "알림 관리", description = "알림 관련 API")
public class NotificationSseController {

    private final SseConnectionManager sseConnectionManager;

    /**
     * 실시간 알림 구독 (Server-Sent Events).
     * 주의: 이 메서드에 @Transactional 을 붙이면 연결이 열려 있는 내내 DB 커넥션을 잡게 된다.
     */
    @Operation(summary = "실시간 알림 구독(SSE)",
        description = "연결 직후 'connect' 이벤트, 새 알림마다 'notification' 이벤트(NotificationDto)를 보낸다. "
            + "주기적으로 ':ping' 주석 라인(하트비트)을 보낸다.")
    @GetMapping(value = "/subscribe", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter subscribe(@RequestHeader("Monew-Request-User-Id") UUID userId,
        HttpServletResponse response) {
        response.setHeader("Cache-Control", "no-cache");
        response.setHeader("X-Accel-Buffering", "no"); // Nginx 등 프록시가 응답을 모아두지 않게
        return sseConnectionManager.connect(userId);
    }
}
