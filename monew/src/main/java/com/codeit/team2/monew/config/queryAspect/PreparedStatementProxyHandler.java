package com.codeit.team2.monew.config.queryAspect;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.util.List;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Profile;

@Profile("dev")
@Slf4j
@RequiredArgsConstructor
public class PreparedStatementProxyHandler implements InvocationHandler {

    private final Object preparedStatement;
    private final QueryStatistics queryStatistics;

    @Override
    public Object invoke(final Object proxy, final Method method, final Object[] args)
        throws Throwable {
        if (isExecuteQuery(method)) {
            // currentTimeMillis 는 1ms 미만 쿼리를 0 으로 기록하므로 nanoTime 으로 측정한다.
            final long beforeTime = System.nanoTime();
            final Object result = method.invoke(preparedStatement, args);
            final long afterTime = System.nanoTime();
            queryStatistics.addQueryCount();
            queryStatistics.addQueryTimeNanos(afterTime - beforeTime);

            return result;
        }
        return method.invoke(preparedStatement, args);
    }

    /**
     * @param method
     * @return 이 메소드가 execute, executeUpdate 등 쿼리를 실행하는 메소드인지 확인함
     */
    private boolean isExecuteQuery(final Method method) {
        List<String> JDBC_QUERY_METHOD = List.of("executeQuery", "execute", "executeUpdate");
        return JDBC_QUERY_METHOD.contains(method.getName());
    }
}
