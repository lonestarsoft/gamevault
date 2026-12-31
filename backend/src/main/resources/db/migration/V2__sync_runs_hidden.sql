-- "Clear recent jobs" hides finished runs from the Recent jobs list but keeps them
-- (they still feed "last sync" and a future history page).
ALTER TABLE sync_runs ADD COLUMN hidden INTEGER NOT NULL DEFAULT 0;
