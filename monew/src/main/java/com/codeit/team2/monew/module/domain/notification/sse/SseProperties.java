package com.codeit.team2.monew.module.domain.notification.sse;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * SSE 연결 설정 (monew.sse.*)
 *
 * @param timeout           연결 최대 유지 시간. 지나면 서버가 끊고 브라우저가 재연결한다. (오래된 연결 정리)
 * @param heartbeatInterval 하트비트 주기. ALB idle timeout(기본 60초)보다 짧아야 한다.
 * @param maxPerUser        사용자 한 명의 최대 연결 수 (탭 여러 개). 넘으면 가장 오래된 연결을 끊는다.
 * @param maxTotal          서버 전체 최대 연결 수. 넘으면 새 연결을 거절한다. (클라이언트는 폴링으로 대체)
 * @param reconnectMinMs    클라이언트 재연결 대기 시간 하한 (배포 직후 재연결 쏠림을 분산)
 * @param reconnectMaxMs    클라이언트 재연결 대기 시간 상한
 */
@ConfigurationProperties(prefix = "monew.sse")
public record SseProperties(
    @DefaultValue("30m") Duration timeout,
    @DefaultValue("25s") Duration heartbeatInterval,
    @DefaultValue("5") int maxPerUser,
    @DefaultValue("5000") int maxTotal,
    @DefaultValue("1000") long reconnectMinMs,
    @DefaultValue("5000") long reconnectMaxMs
) {

}
