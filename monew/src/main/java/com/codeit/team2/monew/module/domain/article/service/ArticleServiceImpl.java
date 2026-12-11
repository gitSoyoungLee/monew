package com.codeit.team2.monew.module.domain.article.service;

import com.codeit.team2.monew.module.domain.article.cache.ArticleListCache;
import com.codeit.team2.monew.module.domain.article.cache.ArticleListSnapshot;
import com.codeit.team2.monew.module.domain.article.dto.ArticleDynamicCounts;
import com.codeit.team2.monew.module.domain.article.dto.ArticleDto;
import com.codeit.team2.monew.module.domain.article.dto.ArticleViewDto;
import com.codeit.team2.monew.module.domain.article.dto.CursorPageResponseArticleDto;
import com.codeit.team2.monew.module.domain.article.dto.request.CursorPageRequestArticleDto;
import com.codeit.team2.monew.module.domain.article.entity.Article;
import com.codeit.team2.monew.module.domain.article.entity.ArticleView;
import com.codeit.team2.monew.module.domain.article.event.ArticleViewCreateEvent;
import com.codeit.team2.monew.module.domain.article.mapper.ArticleMapper;
import com.codeit.team2.monew.module.domain.article.repository.ArticleRepository;
import com.codeit.team2.monew.module.domain.article.repository.ArticleViewRepository;
import com.codeit.team2.monew.module.domain.comment.repository.CommentRepository;
import com.codeit.team2.monew.module.domain.user.entity.User;
import com.codeit.team2.monew.module.domain.user.exception.UserNotFoundException;
import com.codeit.team2.monew.module.domain.user.repository.UserRepository;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.domain.Slice;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;


@Slf4j
@Service
@RequiredArgsConstructor
public class ArticleServiceImpl implements ArticleService {

    /**
     * [측정 전용 브랜치 perf/remeasure-stages] 단계별 재측정용 스위치.
     * in(기본값) = 현재 코드(IN 일괄 조회), n-plus-one = 4a53b00 이전 방식(1e59022 와 같은 루프).
     */
    @Value("${monew.bench.list-mode:in}")
    private String benchListMode = "in";

    private final ArticleRepository articleRepository;
    private final ArticleViewRepository articleViewRepository;
    private final UserRepository userRepository;
    private final ArticleMapper articleMapper;
    private final CommentRepository commentRepository;
    private final ApplicationEventPublisher publisher;
    private final ArticleListCache articleListCache;

    @Transactional
    @Override
    public ArticleViewDto createUserArticleView(UUID userId, UUID articleId) {

        Article article = getArticleOrThrow(articleId);

        User user = userRepository.findById(userId).orElseThrow(() -> {
            log.debug("User Not Found: id={}", userId);
            return new IllegalArgumentException();
        });

        ArticleView articleView = articleViewRepository.findByUserAndArticle(user, article)
            .orElseGet(() -> {
                article.incrementView();
                return articleViewRepository.save(new ArticleView(user, article, Instant.now()));
            });

        // TODO : CommentRepository 완성시 관련 Comment 조회 로직

        // article view 생성 이벤트 발생
        publisher.publishEvent(new ArticleViewCreateEvent(
            articleView,
            user
        ));

        return articleMapper.toResponseDto(article, articleView, userId, 0);
    }

    @Override
    public void softDelete(UUID articleId) {
        Article article = getArticleOrThrow(articleId);

        article.softDelete();
        // TODO : soft delete 시 연관 entity 어떻게 처리할 지
        articleListCache.invalidate("article:softDelete");
    }

    @Override
    public void hardDelete(UUID articleId) {
        Article article = getArticleOrThrow(articleId);

        articleRepository.delete(article);

        // TODO : Comment 도메인 완성시 같이 삭제 (CascadeType)
        articleListCache.invalidate("article:hardDelete");
    }

    private Article getArticleOrThrow(UUID articleId) {
        Article optionalArticle = articleRepository.findById(articleId)
            .orElseThrow(() -> {
                log.debug("Article Not Found: id={}", articleId);
                return new IllegalArgumentException();
            });
        return optionalArticle;
    }

    @Override
    public CursorPageResponseArticleDto findAll(UUID userId,
        CursorPageRequestArticleDto cursorPageRequestArticleDto) {

        if (!userRepository.existsById(userId)) {
            log.debug("User Not Found - userId: {}", userId);
            throw new UserNotFoundException(userId);
        }

        // 기본 조건 첫 페이지: 공용 스냅샷은 캐시에서, 사용자별/동적 값은 요청마다 조회해 합친다.
        if (articleListCache.isCacheable(cursorPageRequestArticleDto)) {
            ArticleListSnapshot snapshot = articleListCache.getFirstPage(
                cursorPageRequestArticleDto.limit());
            return assemble(userId, snapshot);
        }

        Slice<Article> slices = articleRepository.findWithCursor(cursorPageRequestArticleDto);

        List<Article> articles = slices.getContent();
        List<ArticleDto> articleDtos;
        if ("n-plus-one".equals(benchListMode)) {
            // [BENCH: 개선 전] 1e59022 와 같은 루프 - 기사마다 댓글 수 / 조회 여부를 개별 조회 (N+1)
            articleDtos = new java.util.ArrayList<>();
            for (Article article : articles) {
                Long commentCount = commentRepository.countByArticle(article);
                boolean viewedByMe = articleViewRepository.existsByUserIdAndArticleId(userId,
                    article.getId());
                articleDtos.add(new ArticleDto(article.getId(), article.getSource(),
                    article.getSourceUrl(), article.getTitle(), article.getPublishedDate(),
                    article.getSummary(), commentCount, article.getViewCount(), viewedByMe));
            }
        } else {
        List<UUID> articleIds = articles.stream().map(article -> article.getId())
            .collect(Collectors.toList());
        // DTO 매핑을 위해 필요한 값 bulk로 가져오기
        Map<UUID, Long> commentCountMap = commentRepository.countByArticleIds(articleIds).stream()
            .collect(Collectors.toMap(
                row -> (UUID) row[0],  // 첫 번째 컬럼: articleId
                row -> (Long) row[1]   // 두 번째 컬럼: count
            ));
        List<UUID> viewedArticleIds = articleViewRepository.findViewedArticleIds(userId,
            articleIds);

        // Article -> ArticleDto 매핑
        articleDtos = articles.stream()
            .map(article -> {
                Long commentCount = commentCountMap.getOrDefault(article.getId(), 0L);
                boolean viewedByMe = viewedArticleIds.contains(article.getId());
                return articleMapper.toDto(article, commentCount, viewedByMe);
            })
            .toList();
        }

        long totalElements = articleRepository.countFilteredTotalElements(
            cursorPageRequestArticleDto.keyword(), cursorPageRequestArticleDto.interestId(),
            cursorPageRequestArticleDto.sourceIn(),
            cursorPageRequestArticleDto.getPublishDateFromInstant(),
            cursorPageRequestArticleDto.getPublishDateToInstant());

        boolean hasNext = slices.hasNext();

        Object cursor = null;
        if (hasNext && !articles.isEmpty()) {
            ArticleDto last = articleDtos.get(articleDtos.size() - 1);
            switch (cursorPageRequestArticleDto.orderBy()) {
                case publishDate -> cursor = last.publishDate();
                case viewCount -> cursor = last.viewCount();
                case commentCount -> cursor = last.commentCount();
            }
        }

        Instant after =
            (hasNext && !articles.isEmpty()) ? articles.get(articles.size() - 1).getCreatedAt()
                : null;

        return new CursorPageResponseArticleDto(articleDtos, cursor, after, articles.size(),
            totalElements, hasNext);
    }

    /**
     * 캐시된 공용 스냅샷 + 요청마다 조회한 값(조회 여부, 조회수, 댓글 수)으로 응답을 만든다.
     * 스냅샷 객체는 읽기만 하고 수정하지 않는다.
     */
    private CursorPageResponseArticleDto assemble(UUID userId, ArticleListSnapshot snapshot) {
        List<UUID> articleIds = snapshot.items().stream()
            .map(ArticleListSnapshot.Item::id)
            .toList();

        Map<UUID, Long> viewCountById = Map.of();
        Map<UUID, Long> commentCountById = Map.of();
        Set<UUID> viewedArticleIds = Set.of();
        if (!articleIds.isEmpty()) {
            viewCountById = articleRepository.findViewCountsByIds(articleIds).stream()
                .collect(Collectors.toMap(ArticleDynamicCounts::articleId,
                    ArticleDynamicCounts::viewCount));
            commentCountById = commentRepository.countByArticleIds(articleIds).stream()
                .collect(Collectors.toMap(row -> (UUID) row[0], row -> (Long) row[1]));
            viewedArticleIds = new HashSet<>(
                articleViewRepository.findViewedArticleIds(userId, articleIds));
        }

        List<ArticleDto> articleDtos = new ArrayList<>(articleIds.size());
        for (ArticleListSnapshot.Item item : snapshot.items()) {
            Long viewCount = viewCountById.get(item.id());
            if (viewCount == null) {
                // 스냅샷 이후 삭제된 기사 (무효화 직전의 짧은 구간). 응답에서 제외한다.
                continue;
            }
            articleDtos.add(new ArticleDto(item.id(), item.source(), item.sourceUrl(),
                item.title(), item.publishDate(), item.summary(),
                commentCountById.getOrDefault(item.id(), 0L), viewCount,
                viewedArticleIds.contains(item.id())));
        }

        return new CursorPageResponseArticleDto(articleDtos, snapshot.nextCursor(),
            snapshot.nextAfter(), articleDtos.size(), snapshot.totalElements(),
            snapshot.hasNext());
    }
}
