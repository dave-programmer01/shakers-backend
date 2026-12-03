-- Expo push tokens. A user can have several phones; a token belongs to one user at a time.
CREATE TABLE push_tokens (
                             id UUID NOT NULL DEFAULT gen_random_uuid(),
                             user_id UUID NOT NULL,
                             token VARCHAR(255) NOT NULL,
                             created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
                             last_seen_at TIMESTAMPTZ NOT NULL DEFAULT now(),
                             CONSTRAINT pk_push_tokens PRIMARY KEY (id),
                             CONSTRAINT fk_push_token_user FOREIGN KEY (user_id) REFERENCES users (id),
                             -- Also what PushTokenRepository.register's ON CONFLICT (token) relies on
                             CONSTRAINT uq_push_token UNIQUE (token)
);

-- Sending a push looks up every token of the users involved
CREATE INDEX idx_push_tokens_user ON push_tokens (user_id);
