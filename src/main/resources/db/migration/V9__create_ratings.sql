-- One row per player, game and format. Written only by RatingService.apply, under the game's lock.
CREATE TABLE ratings (
                         id UUID NOT NULL DEFAULT gen_random_uuid(),
                         user_id UUID NOT NULL,
                         game_id UUID NOT NULL,
                         format VARCHAR(10) NOT NULL,
                         elo INT NOT NULL DEFAULT 1200,
                         wins INT NOT NULL DEFAULT 0,
                         losses INT NOT NULL DEFAULT 0,
                         current_streak INT NOT NULL DEFAULT 0,
                         best_streak INT NOT NULL DEFAULT 0,
                         -- When they last played (the match's reported_at), not when it was confirmed
                         last_played_at TIMESTAMPTZ,
                         CONSTRAINT pk_ratings PRIMARY KEY (id),
                         CONSTRAINT fk_rating_user FOREIGN KEY (user_id) REFERENCES users (id),
                         CONSTRAINT fk_rating_game FOREIGN KEY (game_id) REFERENCES games (id),
                         CONSTRAINT chk_rating_format CHECK (format IN ('SINGLES', 'DOUBLES')),
                         -- Its index leads with user_id, so it also serves the profile's lookup by user
                         CONSTRAINT uq_rating UNIQUE (user_id, game_id, format)
);

-- The leaderboard: one game and format, highest Elo first
CREATE INDEX idx_ratings_leaderboard ON ratings (game_id, format, elo DESC);
