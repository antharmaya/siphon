-- One row per relay (laptop box, container, any other), so status can show each one and a job
-- records which relay ran it. Replaces the single relay_* rows in settings, which every relay
-- overwrote in turn.

CREATE TABLE IF NOT EXISTS relays (
	host TEXT PRIMARY KEY,
	kind TEXT NOT NULL DEFAULT 'box',
	version TEXT,
	seen_at TEXT NOT NULL
);

ALTER TABLE jobs ADD COLUMN claimed_by TEXT;
