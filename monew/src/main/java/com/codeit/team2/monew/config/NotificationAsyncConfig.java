package com.codeit.team2.monew.config;

import com.codeit.team2.monew.module.domain.notification.sse.SseProperties;
import java.util.concurrent.ThreadPoolExecutor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableAsync;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

/**
 * 알림 비동기 처리용 스레드 풀.
 * DB 작업(알림 생성)과 네트워크 작업(SSE 전송)을 분리해, 느린 클라이언트가 알림 생성을 막지 않게 한다.
 */
@Slf4j
@Configuration
@EnableAsync
@EnableConfigurationProperties(SseProperties.class)
public class NotificationAsyncConfig {

    /**
     * 알림 생성 (DB). 최대 스레드 수는 Hikari 풀(20)보다 충분히 작게.
     * 큐가 가득 차면 호출 스레드가 직접 처리한다. (알림 유실 대신 느려지는 쪽을 택함)
     */
    @Bean(name = "notificationExecutor")
    public ThreadPoolTaskExecutor notificationExecutor() {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(4);
        executor.setMaxPoolSize(8);
        executor.setQueueCapacity(1000);
        executor.setThreadNamePrefix("notification-");
        executor.setRejectedExecutionHandler(new ThreadPoolExecutor.CallerRunsPolicy());
        executor.setWaitForTasksToCompleteOnShutdown(true);
        executor.setAwaitTerminationSeconds(20);
        executor.initialize();
        return executor;
    }

    /**
     * SSE 전송 (네트워크). 큐가 가득 차면 버린다.
     * 버려진 알림은 DB에 있으므로 클라이언트가 재연결/목록 조회 시 받는다.
     */
    @Bean(name = "sseSendExecutor")
    public ThreadPoolTaskExecutor sseSendExecutor() {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(8);
        executor.setMaxPoolSize(16);
        executor.setQueueCapacity(10_000);
        executor.setThreadNamePrefix("sse-send-");
        executor.setRejectedExecutionHandler(new ThreadPoolExecutor.AbortPolicy());
        executor.initialize();
        return executor;
    }
}
