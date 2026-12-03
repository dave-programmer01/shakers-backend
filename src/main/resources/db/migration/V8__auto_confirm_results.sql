-- A result nobody objected to within 24 hours now counts as confirmed, so EXPIRED is retired.
-- Old EXPIRED rows keep resolved_by = NULL, which is how an auto-confirmed match reads from now on.
UPDATE matches SET status = 'CONFIRMED' WHERE status = 'EXPIRED';

-- V6 declared this CHECK inline, so Postgres named it (checked in pg_constraint)
ALTER TABLE matches DROP CONSTRAINT matches_status_check;
ALTER TABLE matches
    ADD CONSTRAINT chk_match_status
        CHECK (status IN ('PENDING', 'CONFIRMED', 'REJECTED'));
