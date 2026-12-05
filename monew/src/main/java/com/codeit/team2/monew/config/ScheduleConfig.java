package com.codeit.team2.monew.config;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * monew.scheduling.enabled=false 로 스케줄러(배치 등)를 끌 수 있다. 기본값은 켜짐.
 * (성능 측정 중 정각/10분 배치가 끼어들어 결과를 오염시키지 않도록 하기 위함)
 */
@Configuration
@EnableScheduling
@ConditionalOnProperty(name = "monew.scheduling.enabled", havingValue = "true", matchIfMissing = true)
public class ScheduleConfig {

}
