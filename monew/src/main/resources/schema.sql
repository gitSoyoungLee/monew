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
-- 관심사 구독자 조회 (관심사 알림 팬아웃)
CREATE INDEX idx_subscriptions_interest ON subscriptions (interest_id);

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
-- 미확인 알림 목록 조회 (user_id + confirmed=false + created_at 커서)
CREATE INDEX idx_notifications_user_unconfirmed ON notifications (user_id, created_at, id) WHERE confirmed = false;
-- 확인 후 일정 기간이 지난 알림 삭제 배치
CREATE INDEX idx_notifications_confirmed_updated ON notifications (updated_at) WHERE confirmed = true;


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
