package com.codeit.team2.monew.module.domain.article.repository;

import com.codeit.team2.monew.module.domain.article.dto.ArticleDynamicCounts;
import com.codeit.team2.monew.module.domain.article.entity.Article;
import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface ArticleRepository extends JpaRepository<Article, UUID>, ArticleCustomRepository {

    List<Article> findAllBySourceUrlIn(Set<String> sourceUrl);

    /**
     * 캐시된 기사 목록에 합칠 조회수를 PK IN 으로 조회한다. 삭제된 기사는 결과에서 빠진다.
     * <p>
     * 처음에는 조회수와 댓글 수를 LEFT JOIN + GROUP BY 한 쿼리로 합쳤으나(쿼리 3회), 측정 결과 그 쿼리는
     * comments 전체를 단일 스레드로 Hash Right Join 하여 기존 댓글 수 IN 쿼리(병렬 Seq Scan)보다 느렸다
     * (기사 10만/댓글 30만 기준 약 19.8ms vs 12.3ms). 그래서 댓글 수는 기존 쿼리를 재사용하고 조회수만 따로 읽는다.
     */
    @Query("""
        SELECT new com.codeit.team2.monew.module.domain.article.dto.ArticleDynamicCounts(
            a.id, a.viewCount, 0L)
        FROM Article a
        WHERE a.id IN :ids AND a.deleted = false
        """)
    List<ArticleDynamicCounts> findViewCountsByIds(@Param("ids") Collection<UUID> ids);
}
