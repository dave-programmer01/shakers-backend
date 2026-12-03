CREATE TABLE games (
                       id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
                       slug VARCHAR(30) NOT NULL UNIQUE,
                       name VARCHAR(50) NOT NULL,
                       category VARCHAR(20) NOT NULL CHECK (category IN ('TABLE_GAME', 'VIDEO_GAME')),
                       active BOOLEAN NOT NULL DEFAULT true,
                       created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

-- UNIQUE (game_id, name) builds an index that leads with game_id, so it already
-- serves lookups by game_id; a separate index on game_id would be a duplicate.
CREATE TABLE game_tables (
                             id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
                             game_id UUID NOT NULL REFERENCES games (id),
                             name VARCHAR(30) NOT NULL,
                             active BOOLEAN NOT NULL DEFAULT true,
                             created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
                             UNIQUE (game_id, name)
);
