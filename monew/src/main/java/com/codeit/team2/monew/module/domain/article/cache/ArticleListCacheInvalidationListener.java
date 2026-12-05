package com.codeit.team2.monew.module.domain.article.cache;

import lombok.RequiredArgsConstructor;
import org.springframework.batch.core.JobExecution;
import org.springframework.batch.core.JobExecutionListener;
import org.springframework.stereotype.Component;

/**
 * 기사 수집 배치가 끝나면 기사 목록 캐시를 무효화(버전 증가)하고 기본 페이지를 다시 채운다.
 * <p>
 * 배치는 청크 단위로 커밋하므로 실패(FAILED)로 끝나도 일부 기사는 이미 DB 에 들어가 있다.
 * 그래서 종료 상태와 관계없이 무효화한다.
 */
@Component
@RequiredArgsConstructor
public class ArticleListCacheInvalidationListener implements JobExecutionListener {

    private final ArticleListCache articleListCache;

    @Override
    public void afterJob(JobExecution jobExecution) {
        articleListCache.invalidateAndWarmUp(
            "batch:" + jobExecution.getJobInstance().getJobName() + ":"
                + jobExecution.getStatus());
    }
}
