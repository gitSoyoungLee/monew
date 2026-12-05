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
     * 캐시된 기사 목록에 합칠 동적 값(조회수, 댓글 수)을 PK IN 으로 한 번에 조회한다.
     * 삭제된 기사는 결과에서 빠지므로, 캐시 스냅샷에 남아 있더라도 응답에서 제외할 수 있다.
     */
    @Query("""
        SELECT new com.codeit.team2.monew.module.domain.article.dto.ArticleDynamicCounts(
            a.id, a.viewCount, COUNT(c.id))
        FROM Article a
        LEFT JOIN Comment c ON c.article = a AND c.deleted = false
        WHERE a.id IN :ids AND a.deleted = false
        GROUP BY a.id, a.viewCount
        """)
    List<ArticleDynamicCounts> findDynamicCountsByIds(@Param("ids") Collection<UUID> ids);
}
