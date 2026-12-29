-- Per-account cloud sync and PC/device model relay. A device row belongs to the
-- authenticated account; the relay queue holds one completion per request and
-- its body never carries a caller-supplied owner. Apply to Cloud D1 with
-- CREATE IF NOT EXISTS only; existing accounts/snapshots are not reset.
CREATE TABLE IF NOT EXISTS cloud_user_state (
  user_id TEXT PRIMARY KEY,
  version INTEGER NOT NULL DEFAULT 0,
  payload TEXT NOT NULL DEFAULT '{}',
  size INTEGER NOT NULL DEFAULT 0,
  device_id TEXT NOT NULL DEFAULT '',
  updated_at INTEGER NOT NULL
);
CREATE TABLE IF NOT EXISTS cloud_devices (
  user_id TEXT NOT NULL,
  device_id TEXT NOT NULL,
  name TEXT NOT NULL DEFAULT '',
  platform TEXT NOT NULL DEFAULT '',
  models TEXT NOT NULL DEFAULT '[]',
  status TEXT NOT NULL DEFAULT 'online',
  last_seen INTEGER NOT NULL,
  created_at INTEGER NOT NULL,
  PRIMARY KEY (user_id, device_id)
);
CREATE INDEX IF NOT EXISTS cloud_devices_seen ON cloud_devices(user_id, last_seen);
CREATE TABLE IF NOT EXISTS cloud_relay_requests (
  id TEXT PRIMARY KEY,
  user_id TEXT NOT NULL,
  device_id TEXT NOT NULL,
  model TEXT NOT NULL,
  body TEXT NOT NULL,
  status TEXT NOT NULL DEFAULT 'pending',
  response TEXT,
  error TEXT,
  created_at INTEGER NOT NULL,
  claimed_at INTEGER,
  finished_at INTEGER
);
CREATE INDEX IF NOT EXISTS cloud_relay_owner ON cloud_relay_requests(user_id, device_id, status, created_at);
CREATE INDEX IF NOT EXISTS cloud_relay_age ON cloud_relay_requests(created_at);
