CREATE TABLE matches (
                         id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
                         game_id UUID NOT NULL REFERENCES games (id),
                         -- Null for challenges (v2)
                         table_id UUID REFERENCES game_tables (id),
                         format VARCHAR(10) NOT NULL CHECK (format IN ('SINGLES', 'DOUBLES')),
                         status VARCHAR(10) NOT NULL CHECK (status IN ('PENDING', 'CONFIRMED', 'REJECTED', 'EXPIRED')),
                         -- False if any player is a guest
                         rated BOOLEAN NOT NULL,
                         reported_by UUID NOT NULL REFERENCES users (id),
                         reported_at TIMESTAMPTZ NOT NULL DEFAULT now(),
                         resolved_at TIMESTAMPTZ,
                         resolved_by UUID REFERENCES users (id),
                         -- Optimistic lock: two losers confirming at once, or a confirm racing the expiry job (T14)
                         version BIGINT NOT NULL DEFAULT 0
);

-- For the expiry job (T14): PENDING matches reported before a cutoff
CREATE INDEX idx_matches_status_reported ON matches (status, reported_at);

CREATE TABLE match_participants (
                                    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
                                    match_id UUID NOT NULL REFERENCES matches (id),
                                    user_id UUID REFERENCES users (id),
                                    guest_name VARCHAR(30),
                                    side CHAR(1) NOT NULL CHECK (side IN ('A', 'B')),
                                    result VARCHAR(4) NOT NULL CHECK (result IN ('WIN', 'LOSS')),
                                    -- Each participant is exactly one of a user or a guest
                                    CHECK ((user_id IS NULL) <> (guest_name IS NULL))
);

CREATE INDEX idx_match_participants_match ON match_participants (match_id);
CREATE INDEX idx_match_participants_user ON match_participants (user_id);
