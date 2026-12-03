-- No position column: position is the order of joined_at, then id. Stored positions would
-- need renumbering behind everyone who leaves.
CREATE TABLE queue_parties (
                               id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
                               game_id UUID NOT NULL REFERENCES games (id),
                               table_id UUID REFERENCES game_tables (id),
                               status VARCHAR(20) NOT NULL CHECK (status IN ('WAITING', 'PLAYING', 'DONE', 'LEFT')),
                               joined_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

-- "Who's waiting for this game, in order"
CREATE INDEX idx_queue_parties_game_status_joined ON queue_parties (game_id, status, joined_at);

CREATE TABLE queue_party_members (
                                     id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
                                     party_id UUID NOT NULL REFERENCES queue_parties (id),
                                     user_id UUID REFERENCES users (id),
                                     guest_name VARCHAR(30),
                                     active BOOLEAN NOT NULL DEFAULT true,
                                     -- Each member is exactly one of a user or a guest
                                     CHECK ((user_id IS NULL) <> (guest_name IS NULL))
);

-- Loading a party's members is a lookup by party_id, and Postgres doesn't index foreign keys
CREATE INDEX idx_queue_party_members_party ON queue_party_members (party_id);

-- One active party per user across all games, so nobody can be called to two tables at once.
-- This is the real guarantee: joins to different games hold different locks.
CREATE UNIQUE INDEX idx_queue_party_members_one_active_party
    ON queue_party_members (user_id) WHERE active AND user_id IS NOT NULL;
