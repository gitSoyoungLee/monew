package com.codeit.team2.monew.module.domain.article.cache;

/**
 * 기사 목록 캐시의 "세대(version)". 캐시 키에 포함된다.
 * <p>
 * 무효화 = 버전 증가. 키를 직접 삭제(evict)하는 방식은 "무효화 직전에 DB에서 옛 데이터를 읽은 요청이
 * 무효화 직후에 캐시에 다시 써 넣는" 경쟁 조건이 있다. 버전 방식에서는 그런 늦은 쓰기가 이전 버전 키에만
 * 들어가므로 아무도 읽지 않고 TTL로 사라진다.
 */
public interface ArticleListCacheVersion {

    /**
     * 현재 버전. 저장소 장애 시 런타임 예외를 던진다 (호출 측에서 DB 직접 조회로 우회).
     */
    long current();

    /**
     * 버전을 1 올린다 (= 기존 캐시 전체 무효화).
     */
    long increment();
}
