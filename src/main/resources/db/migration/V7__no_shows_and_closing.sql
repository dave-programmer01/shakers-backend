-- pulled_at: when fillTables put the party on a table. checked_in_at: when they tapped "I'm here".
-- A party that hasn't checked in can be skipped 2 minutes after it was pulled.
ALTER TABLE queue_parties
    ADD COLUMN pulled_at TIMESTAMPTZ,
    ADD COLUMN checked_in_at TIMESTAMPTZ;

-- Parties already at a table: the earliest they could have been pulled
UPDATE queue_parties SET pulled_at = joined_at WHERE status = 'PLAYING';

-- V5 declared this CHECK inline, so Postgres named it (checked in pg_constraint). Constraints get
-- explicit names from here on, so later migrations don't depend on a generated one.
ALTER TABLE queue_parties DROP CONSTRAINT queue_parties_status_check;
ALTER TABLE queue_parties
    ADD CONSTRAINT chk_party_status
        CHECK (status IN ('WAITING', 'PLAYING', 'DONE', 'LEFT', 'NO_SHOW', 'CLOSED'));
