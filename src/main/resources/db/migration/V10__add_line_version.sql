-- Goes up by 1 on every change to the game's line, under the game lock (LineService.lockForLineChange).
-- Snapshots carry it, so the app can ignore one that's older than what it already has.
ALTER TABLE games ADD COLUMN line_version BIGINT NOT NULL DEFAULT 0;
