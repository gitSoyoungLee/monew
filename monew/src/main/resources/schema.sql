CREATE EXTENSION IF NOT EXISTS pg_trgm;

DROP TABLE IF EXISTS comment_likes;
DROP TABLE IF EXISTS comments;
DROP TABLE IF EXISTS notifications;
DROP TABLE IF EXISTS interest_keywords;
DROP TABLE IF EXISTS subscriptions;
DROP TABLE IF EXISTS article_views;
DROP TABLE IF EXISTS article_interests;
DROP TABLE IF EXISTS articles CASCADE;
DROP TABLE IF EXISTS users;
DROP TABLE IF EXISTS interests CASCADE;
DROP TABLE IF EXISTS keywords;
DROP TABLE IF EXISTS dummy_articles;

CREATE TABLE interests
(
    id               UUID                     NOT NULL PRIMARY KEY,
    name             VARCHAR(100)             NOT NULL UNIQUE,
    subscriber_count BIGINT DEFAULT 0         NOT NULL,
    created_at       TIMESTAMP WITH TIME ZONE NOT NULL,
    updated_at       TIMESTAMP WITH TIME ZONE NULL
);

CREATE TABLE keywords
(
    id         UUID                     NOT NULL PRIMARY KEY,
    name       VARCHAR(50)              NOT NULL UNIQUE,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
    updated_at TIMESTAMP WITH TIME ZONE NULL
);

CREATE TABLE interest_keywords
(
    id          UUID                     NOT NULL PRIMARY KEY,
    interest_id UUID                     NOT NULL,
    keyword_id  UUID                     NOT NULL,
    created_at  TIMESTAMP WITH TIME ZONE NOT NULL,
    updated_at  TIMESTAMP WITH TIME ZONE NULL,
    FOREIGN KEY (interest_id) REFERENCES interests (id) ON DELETE CASCADE,
    FOREIGN KEY (keyword_id) REFERENCES keywords (id) ON DELETE CASCADE
);
CREATE INDEX idx_interest_keyword_keyword_id ON interest_keywords(keyword_id);

CREATE TABLE users
(
    id         UUID                     NOT NULL PRIMARY KEY,
    email      VARCHAR(255)             NOT NULL UNIQUE,
    nickname   VARCHAR(100)             NOT NULL UNIQUE,
    password   VARCHAR(255)             NOT NULL,
    deleted    BOOLEAN                  NOT NULL DEFAULT false,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
    updated_at TIMESTAMP WITH TIME ZONE NULL
);

CREATE TABLE articles
(
    id             UUID                     NOT NULL PRIMARY KEY,
    title          VARCHAR(255)             NOT NULL,
    source         VARCHAR(255)             NOT NULL,
    source_url     TEXT             NOT NULL UNIQUE,
    summary        TEXT                     NULL,
    view_count     BIGINT                   NOT NULL DEFAULT 0,
    published_date TIMESTAMP WITH TIME ZONE NOT NULL,
    deleted        BOOLEAN                  NOT NULL DEFAULT false,
    created_at     TIMESTAMP WITH TIME ZONE NOT NULL,
    updated_at     TIMESTAMP WITH TIME ZONE NULL
);

CREATE TABLE article_views
(
    id         UUID                     NOT NULL PRIMARY KEY,
    user_id    UUID                     NOT NULL,
    article_id UUID                     NOT NULL,
    viewed_at  TIMESTAMP WITH TIME ZONE NOT NULL,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
    updated_at TIMESTAMP WITH TIME ZONE NULL,
    FOREIGN KEY (user_id) REFERENCES users (id) ON DELETE CASCADE,
    FOREIGN KEY (article_id) REFERENCES articles (id) ON DELETE CASCADE,
    UNIQUE (user_id, article_id)
);

CREATE TABLE article_interests
(
    id          UUID                     NOT NULL PRIMARY KEY,
    article_id  UUID                     NOT NULL,
    interest_id UUID                     NOT NULL,
    created_at  TIMESTAMP WITH TIME ZONE NOT NULL,
    updated_at  TIMESTAMP WITH TIME ZONE NULL,
    FOREIGN KEY (article_id) REFERENCES articles (id) ON DELETE CASCADE,
    FOREIGN KEY (interest_id) REFERENCES interests (id) ON DELETE CASCADE,
    UNIQUE (article_id, interest_id)
);

CREATE TABLE subscriptions
(
    id          UUID                     NOT NULL PRIMARY KEY,
    user_id     UUID                     NOT NULL,
    interest_id UUID                     NOT NULL,
    created_at  TIMESTAMP WITH TIME ZONE NOT NULL,
    updated_at  TIMESTAMP WITH TIME ZONE NULL,
    FOREIGN KEY (user_id) REFERENCES users (id) ON DELETE CASCADE,
    FOREIGN KEY (interest_id) REFERENCES interests (id) ON DELETE CASCADE,
    UNIQUE (user_id, interest_id)
);

CREATE TABLE comments
(
    id         UUID                     NOT NULL PRIMARY KEY,
    user_id    UUID                     NOT NULL,
    article_id UUID                     NOT NULL,
    content    TEXT                     NOT NULL,
    like_count BIGINT                   NOT NULL DEFAULT 0,
    deleted    BOOLEAN                  NOT NULL DEFAULT false,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
    updated_at TIMESTAMP WITH TIME ZONE NULL,
    FOREIGN KEY (user_id) REFERENCES users (id) ON DELETE CASCADE,
    FOREIGN KEY (article_id) REFERENCES articles (id) ON DELETE CASCADE
);
-- 기사별 댓글 수 집계(WHERE article_id IN (...) AND deleted = false GROUP BY article_id)와
-- 기사 하드 삭제 시 ON DELETE CASCADE 가 comments 를 article_id 로 찾을 때 사용.
-- deleted 조건을 넣은 부분 인덱스로 만들지 않은 이유: CASCADE 는 삭제된 댓글도 찾아야 함 (docs/cache-experiment.md 10장)
CREATE INDEX idx_comments_article_id ON comments (article_id);

CREATE TABLE comment_likes
(
    id         UUID                     NOT NULL PRIMARY KEY,
    user_id    UUID                     NOT NULL,
    comment_id UUID                     NOT NULL,
    liked_at   TIMESTAMP WITH TIME ZONE NOT NULL,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
    updated_at TIMESTAMP WITH TIME ZONE NULL,
    FOREIGN KEY (user_id) REFERENCES users (id) ON DELETE CASCADE,
    FOREIGN KEY (comment_id) REFERENCES comments (id) ON DELETE CASCADE,
    UNIQUE (user_id, comment_id)
);

CREATE TABLE notifications
(
    id            UUID                     NOT NULL PRIMARY KEY,
    user_id       UUID                     NOT NULL,
    content       VARCHAR(255)             NOT NULL,
    resource_type VARCHAR(50)              NOT NULL,
    resource_id   UUID                     NOT NULL,
    confirmed     BOOLEAN                  NOT NULL DEFAULT false,
    created_at    TIMESTAMP WITH TIME ZONE NOT NULL,
    updated_at    TIMESTAMP WITH TIME ZONE NULL,
    FOREIGN KEY (user_id) REFERENCES users (id) ON DELETE CASCADE
);


CREATE TABLE dummy_articles
(
    id             UUID                     NOT NULL PRIMARY KEY,
    title          VARCHAR(255)             NOT NULL,
    source         VARCHAR(255)             NOT NULL,
    source_url     TEXT             NOT NULL UNIQUE,
    summary        TEXT                     NULL,
    view_count     BIGINT                   NOT NULL DEFAULT 0,
    published_date TIMESTAMP WITH TIME ZONE NOT NULL,
    deleted        BOOLEAN                  NOT NULL DEFAULT false
);
