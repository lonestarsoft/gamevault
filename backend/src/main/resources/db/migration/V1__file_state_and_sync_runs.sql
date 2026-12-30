-- Per-file state, keyed by console folder name and path relative to it.
-- Times are epoch milliseconds.
CREATE TABLE file_state (
    console           TEXT    NOT NULL,
    rel_path          TEXT    NOT NULL,
    -- Local SHA-1 cache: valid only while the file still has this size and mtime
    local_size        INTEGER,
    local_mtime       INTEGER,
    local_sha1        TEXT,
    -- Result of the last B2 check of this path. remote_size is NULL when the
    -- file was not in B2 at that check.
    remote_checked_at INTEGER,
    remote_size       INTEGER,
    remote_sha1       TEXT,
    last_verified_at  INTEGER,
    last_uploaded_at  INTEGER,
    PRIMARY KEY (console, rel_path)
);

-- One verify or upload job. path is NULL for a whole console, else a game or file path.
CREATE TABLE sync_runs (
    id            INTEGER PRIMARY KEY AUTOINCREMENT,
    console       TEXT    NOT NULL,
    path          TEXT,
    action        TEXT    NOT NULL,  -- verify | upload
    status        TEXT    NOT NULL,  -- queued | running | succeeded | failed | cancelled
    created_at    INTEGER NOT NULL,
    started_at    INTEGER,
    finished_at   INTEGER,
    files_total   INTEGER NOT NULL DEFAULT 0,
    files_done    INTEGER NOT NULL DEFAULT 0,
    bytes_total   INTEGER NOT NULL DEFAULT 0,
    bytes_done    INTEGER NOT NULL DEFAULT 0,
    uploaded      INTEGER NOT NULL DEFAULT 0,
    verified      INTEGER NOT NULL DEFAULT 0,
    mismatched    INTEGER NOT NULL DEFAULT 0,
    not_synced    INTEGER NOT NULL DEFAULT 0,
    remote_only   INTEGER NOT NULL DEFAULT 0,
    message       TEXT,
    errors        TEXT                -- one "path<TAB>message" per line
);

CREATE INDEX sync_runs_console_finished ON sync_runs (console, finished_at);
