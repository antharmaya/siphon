-- Siphon Hub D1 schema: pairing, jobs, R2 vault items, settings, and SSE event log.

CREATE TABLE IF NOT EXISTS devices (
	id TEXT PRIMARY KEY,
	name TEXT NOT NULL,
	email TEXT NOT NULL,
	token_hash TEXT NOT NULL UNIQUE,
	created_at TEXT NOT NULL,
	last_seen TEXT,
	revoked_at TEXT
);

CREATE TABLE IF NOT EXISTS pair_codes (
	code_hash TEXT PRIMARY KEY,
	email TEXT NOT NULL,
	created_at TEXT NOT NULL,
	expires_at TEXT NOT NULL,
	used_at TEXT
);

CREATE TABLE IF NOT EXISTS pair_failures (
	day TEXT PRIMARY KEY,
	count INTEGER NOT NULL DEFAULT 0
);

CREATE TABLE IF NOT EXISTS jobs (
	id TEXT PRIMARY KEY,
	url TEXT NOT NULL,
	status TEXT NOT NULL DEFAULT 'pending',
	stage TEXT,
	title TEXT,
	preset TEXT NOT NULL DEFAULT 'best',
	audio INTEGER NOT NULL DEFAULT 0,
	format TEXT,
	section TEXT,
	sponsorblock INTEGER NOT NULL DEFAULT 0,
	playlist INTEGER NOT NULL DEFAULT 0,
	dest TEXT NOT NULL DEFAULT 'r2',
	priority INTEGER NOT NULL DEFAULT 0,
	category TEXT,
	tags_json TEXT NOT NULL DEFAULT '[]',
	found_json TEXT NOT NULL DEFAULT '[]',
	tried_json TEXT NOT NULL DEFAULT '[]',
	chosen_json TEXT,
	files_json TEXT NOT NULL DEFAULT '[]',
	vault_ids_json TEXT NOT NULL DEFAULT '[]',
	remote_json TEXT NOT NULL DEFAULT '[]',
	logs_json TEXT NOT NULL DEFAULT '[]',
	size INTEGER,
	progress_json TEXT,
	error TEXT,
	added TEXT NOT NULL,
	started TEXT,
	finished TEXT,
	updated_at TEXT NOT NULL,
	created_by TEXT NOT NULL DEFAULT ''
);

CREATE INDEX IF NOT EXISTS idx_jobs_status_added ON jobs (status, priority DESC, added DESC);

CREATE TABLE IF NOT EXISTS vault_items (
	id TEXT PRIMARY KEY,
	job_id TEXT,
	device_id TEXT,
	r2_key TEXT NOT NULL UNIQUE,
	name TEXT NOT NULL,
	mime TEXT NOT NULL,
	size INTEGER NOT NULL,
	sha256 TEXT,
	source_url TEXT,
	source_kind TEXT,
	title TEXT,
	upload_id TEXT,
	status TEXT NOT NULL DEFAULT 'uploading',
	created_at TEXT NOT NULL,
	updated_at TEXT NOT NULL
);

CREATE INDEX IF NOT EXISTS idx_vault_status_created ON vault_items (status, created_at DESC);

CREATE TABLE IF NOT EXISTS settings (
	key TEXT PRIMARY KEY,
	value TEXT NOT NULL
);

INSERT OR IGNORE INTO settings (key, value) VALUES ('concurrency', '2');
INSERT OR IGNORE INTO settings (key, value) VALUES ('rate_limit', 'null');

CREATE TABLE IF NOT EXISTS events (
	seq INTEGER PRIMARY KEY AUTOINCREMENT,
	kind TEXT NOT NULL,
	payload_json TEXT NOT NULL,
	created_at TEXT NOT NULL
);
