package com.codeit.team2.monew.config.queryAspect;

import java.lang.reflect.Proxy;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.annotation.Around;
import org.aspectj.lang.annotation.Aspect;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

@Aspect
@Component
@Profile("dev")
@Slf4j
@RequiredArgsConstructor
public class QueryStatisticsAop {

    private final QueryStatistics queryStatistics;

    @Around("execution(* javax.sql.DataSource.getConnection())")
    public Object getConnection(ProceedingJoinPoint joinPoint) throws Throwable {
        if (RequestContextHolder.getRequestAttributes() == null) {
            // HTTP 요청이 아닌 경우 AOP를 건너뛰고 원래대로 실행
            return joinPoint.proceed();
        }
        Object connection = joinPoint.proceed();
        return Proxy.newProxyInstance(
            connection.getClass().getClassLoader(),
            connection.getClass().getInterfaces(),
            new ConnectionProxyHandler(connection, queryStatistics)
        );
    }

    @Around("within(@org.springframework.web.bind.annotation.RestController *)")
    public Object calculateExecutionTime(final ProceedingJoinPoint joinPoint) throws Throwable {
        ServletRequestAttributes attributes =
            (ServletRequestAttributes) RequestContextHolder.getRequestAttributes();
        if (attributes != null) {
            queryStatistics.setApiUrl(
                attributes.getRequest().getMethod() + " " + attributes.getRequest()
                    .getRequestURI());
        }

        long start = System.nanoTime();
        Object result = joinPoint.proceed();
        double elapsedMs = (System.nanoTime() - start) / 1_000_000.0;

        // Elapsed = 컨트롤러 메서드 실행 시간(서버 내부 응답 시간). 직렬화·필터·네트워크 시간은 포함하지 않는다.
        log.info("Query Statistics: URL = {},  Query Count = {}, Query Time = {}(ms), Elapsed = {}(ms)",
            queryStatistics.getApiUrl(), queryStatistics.getQueryCounts(),
            String.format("%.3f", queryStatistics.getQueryTime()),
            String.format("%.3f", elapsedMs));
        return result;
    }
}
