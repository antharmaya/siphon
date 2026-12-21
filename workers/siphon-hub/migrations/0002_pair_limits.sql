-- Per-IP pairing limits (replaces the single daily counter in pair_failures, which any
-- stranger could use up). Buckets look like "10m:<window>:<ip hash>" and "day:<window>:<ip hash>".
-- The daily maintenance cron deletes buckets older than two days.

CREATE TABLE IF NOT EXISTS pair_limits (
	bucket TEXT PRIMARY KEY,
	count INTEGER NOT NULL DEFAULT 0,
	updated_at TEXT NOT NULL
);

CREATE INDEX IF NOT EXISTS idx_pair_limits_updated ON pair_limits (updated_at);
