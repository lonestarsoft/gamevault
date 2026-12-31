# GameVault: Technical Specification (v1.0)

This is the technical reference for GameVault 1.0: what it runs on, how it is configured, how it stores data, every API endpoint, and how each operation maps to rclone. For what the app is and how to deploy it, see [README.md](README.md).

> **Intended use:** GameVault is for backing up and archiving games you legally own, and nothing else. It is not for piracy or anything that violates copyright law. It copies your own files, unchanged, to your own private storage, and never decrypts or circumvents copy protection. See the [legal notice](README.md#legal-notice-and-intended-use).

---

## 1. Runtime and versions

### Containers

| Container | Base image | Runs as | Listens on | Published |
|---|---|---|---|---|
| `frontend` | `nginx:1.28-alpine` (built from `node:22-alpine`) | nginx default | 80 | **Yes**: `${APP_PORT:-8088}:80`, the only published port |
| `backend` | `eclipse-temurin:25-jre` (built with `maven:3.9-eclipse-temurin-25`) | `app`, uid/gid 10001 | 8080 | No (internal network only) |
| `rclone` | `rclone/rclone:${RCLONE_VERSION:-latest}` (tested with v1.75.2) | root (image default) | 5572 (RC API) | **No, never** |

All three share one bridge network named `gamevault`. The backend JVM runs with `-XX:MaxRAMPercentage=75 --enable-native-access=ALL-UNNAMED` (the latter is for sqlite-jdbc's native library). Expect roughly 200 to 400 MB of RAM for the JVM.

### Backend

| Component | Version |
|---|---|
| Java | 25 (Eclipse Temurin) |
| Spring Boot | 4.1.1 (Spring Framework 7.0.9, Spring MVC, embedded Tomcat 11.0.24) |
| JSON | Jackson 3.1.5 (`tools.jackson`; annotations from `com.fasterxml.jackson.annotation`) |
| Database | SQLite via `org.xerial:sqlite-jdbc` 3.53.2.1 |
| Migrations | Flyway 12.4.0 (SQLite support is in `flyway-core`) |
| Connection pool | HikariCP 7.0.2, pool size **1** |
| DB access | Spring `JdbcClient` (no JPA/Hibernate) |
| HTTP client (rclone) | Spring `RestClient` on the JDK `HttpClient` |
| Build | Maven 3.9 (system Maven; the repo has no Maven wrapper files) |

### Frontend

| Component | Version |
|---|---|
| React / React DOM | 19.3.1 |
| TypeScript | 6.0.3 (`erasableSyntaxOnly`: no parameter properties or enums) |
| Vite | 8.3.4 with `@vitejs/plugin-react` 6.1.2 |
| TanStack Query | 5.104.5 (all server state, polling) |
| TanStack Table | 9.3.1 (installed for planned sorting/filtering; not used yet) |
| Linter | oxlint 1.89 |
| Fonts | "Press Start 2P" and "VT323" from Google Fonts (falls back to monospace offline) |

The UI is a single page with hash routes: `#/` (consoles) and `#/consoles/{id}` (one console's games). Polling: jobs every 1 s while any job is queued or running, otherwise every 15 s; `/api/status` every 30 s.

### Tooling

- CI: GitHub Actions (`actions/checkout@v7`, `setup-java@v6`, `setup-node@v7`, `docker/setup-buildx-action@v4`, `login-action@v4`, `metadata-action@v6`, `build-push-action@v7`).
- Registry: GitHub Container Registry, private packages `ghcr.io/<owner>/<repo>-api` and `ghcr.io/<owner>/<repo>-ui`.

---

## 2. Configuration

### Stack variables (`.env` or Portainer stack environment)

| Variable | Required | Default | Purpose |
|---|---|---|---|
| `GAMES_DIR` | **yes** | | Absolute host path of the games folder (one subfolder per console). Mounted read-only at `/data` in `backend` and `rclone` |
| `RCLONE_CONF` | **yes** | | Absolute host path of the existing `rclone.conf` **file**. Mounted read-only at `/config/rclone/rclone.conf` |
| `RCLONE_REMOTE` | **yes** | | Name of the B2 remote in `rclone.conf` |
| `B2_BUCKET` | **yes** | | Bucket name |
| `RC_PASS` | **yes** | | Password for the internal rclone RC API (used by both `rclone` and `backend`) |
| `RC_USER` | no | `gamevault` | User for the internal rclone RC API |
| `B2_PREFIX` | no | empty | Folder inside the bucket |
| `APP_PORT` | no | `8088` | Host port for the UI |
| `GAME_DEPTHS` | no | empty (all depth 1) | Per-console game depth, `console=depth[,console=depth...]`, e.g. `3ds=2` (see 4.1) |
| `RCLONE_BWLIMIT` | no | `off` | Passed to `rclone rcd --bwlimit`, e.g. `10M` or `"08:00,5M 23:00,off"` |
| `RCLONE_LOG_LEVEL` | no | `INFO` | rclone log level (`DEBUG` also shows low-level retries) |
| `RCLONE_VERSION` | no | `latest` | rclone image tag |
| `TZ` | no | `UTC` | Time zone for container logs (e.g. `America/Chicago`); the UI always shows the browser's local time |
| `API_IMAGE` | no | `gamevault-api:local` | Backend image. Set to `ghcr.io/<owner>/<repo>-api:<tag>` to deploy a release |
| `UI_IMAGE` | no | `gamevault-ui:local` | Frontend image. Set to `ghcr.io/<owner>/<repo>-ui:<tag>` to deploy a release |
| `PULL_POLICY` | no | `build` | `build` builds from source; `always` pulls `API_IMAGE`/`UI_IMAGE` |

`GAMES_DIR` and `RCLONE_CONF` use the long bind syntax with `create_host_path: false`: a path that doesn't exist stops the deploy ("bind source path does not exist") instead of Docker creating an empty directory there.

Once uploads have started, don't change `RCLONE_REMOTE`, `B2_BUCKET` or `B2_PREFIX`: stored state is keyed by path, so everything would read as "not in B2".

### Backend environment (set by the compose file)

| Env var | Spring property | Value in compose |
|---|---|---|
| `GAMES_ROOT` | `gamevault.games-root` | `/data` |
| `GAME_DEPTHS` | `gamevault.game-depths` | from the stack |
| `RCLONE_URL` | `gamevault.rclone.url` | `http://rclone:5572` |
| `RCLONE_USER` / `RCLONE_PASS` | `gamevault.rclone.user` / `.pass` | `RC_USER` / `RC_PASS` |
| `RCLONE_REMOTE` | `gamevault.rclone.remote` | from the stack |
| `B2_BUCKET` / `B2_PREFIX` | `gamevault.rclone.bucket` / `.prefix` | from the stack |
| `RCLONE_GAMES_ROOT` | `gamevault.rclone.games-root` | `/data` (the games folder as the rclone container sees it) |
| `DB_PATH` | part of `spring.datasource.url` | `/var/lib/gamevault/gamevault.db` (named volume `gamevault-app-data`) |

The datasource URL is `jdbc:sqlite:${DB_PATH}?journal_mode=WAL&busy_timeout=10000&synchronous=NORMAL&foreign_keys=true`.

### Paths in B2

`<RCLONE_REMOTE>:<B2_BUCKET>[/<B2_PREFIX>]/<console>/<relPath>`. The local source for uploads is `<RCLONE_GAMES_ROOT>/<console>/<relPath>` inside the rclone container.

---

## 3. Hard rules

1. The games folder is mounted **read-only** in every container.
2. Uploads use `operations/copyfile` with `Immutable`. **Never** `sync`, never a server-side move.
3. A `mismatch` is **never** overwritten.
4. **Nothing is ever deleted** from B2.
5. **One job at a time**, globally; overlapping jobs are rejected. There is no "sync everything" action.
6. Only nginx publishes a port; the backend and the rclone RC API are internal.
7. The B2 application key should be scoped to one bucket, ideally without delete permission.
8. Secrets live in stack variables or `.env`, never in git.

---

## 4. Behaviour

### 4.1 Consoles, games and groups

- Every first-level folder of `GAMES_ROOT` is a **console**, shown by its folder name. Consoles that exist only in B2 (after a job has seen them) are shown too.
- A console's **game depth** (`GAME_DEPTHS`, default 1) decides which paths are games: a file's game is the first *depth* segments of its path relative to the console folder; the segments above are its **group**. Examples: `ps2/Sample Adventure.chd` (depth 1, file game); `gamecube/Sample Explorer/a8f2c1.rvz` (depth 1, folder game); `3ds/USA/Sample Dungeon.3ds` (depth 2, group `USA`). A file above game depth is its own game with no group.
- Ignored: names starting with `.`, and `@eaDir`, `#recycle`, `Thumbs.db`, `desktop.ini`, `$RECYCLE.BIN`, `System Volume Information`, `lost+found`. Symlinks are not followed.
- A scan reads only names, sizes and mtimes. The first scan runs on the first request after startup; later scans run on demand and report what changed (consoles and games added or removed, games whose files were added, removed, resized or touched).

### 4.2 File statuses

Computed per file from stored state and the file's current size and mtime:

| Status | Meaning |
|---|---|
| `verified` | In B2 with the same size and SHA-1 |
| `mismatch` | In B2, but size or SHA-1 differs. Reported, never overwritten |
| `not_synced` | Local only (B2 was checked and doesn't have it) |
| `remote_only` | In B2 only (no longer local). Never deleted |
| `unchecked` | Never compared with B2, or the file changed (size/mtime) since it was hashed |

A size difference is a mismatch even before hashing. Games, groups and consoles take the **worst** status of their files, in this order: `mismatch` > `not_synced` > `unchecked` > `remote_only` > `verified`. Every level also reports per-status **file** counts. A game's `lastVerifiedAt` is set only when it is verified (the oldest of its files' times); `lastUploadedAt` is the newest upload of any of its files.

### 4.3 Jobs

Two actions, each scoped to a whole console (`path` null), a game (`path` = the game's `relPath`) or one file (`path` = the file's `relPath`):

- **verify**: re-hash every local file in scope (SHA-1, 1 MB streaming buffer), list the scope in B2, compare. Never uploads.
- **upload**: list the scope in B2; upload only files missing from B2; read B2's SHA-1 back and compare. Files already in B2 are compared using the cached local hash (hashed first if the cache is stale). Mismatches are reported, never re-uploaded.

Execution:

1. **Preflight**: `config/listremotes`; a problem fails the job before any file is touched.
2. **Listing**: list (folder scope) or stat (file scope) in B2. Store the result for every path in scope; forget rows that are neither local nor in B2.
3. **Per file, in path order**: hash if needed (`hashing`), compare (`verifying`), or upload then stat and compare (`uploading`, then `verifying`). A failure in one file is recorded as an issue and the job continues.

Rules:

- **One worker thread.** Jobs run one at a time; others wait in a queue (`queued`).
- **Overlap**: a new job is rejected with 409 if a queued or running job in the same console has a path that equals, contains or is contained by its path (null contains everything).
- **Cancel**: a queued job is removed immediately; a running job stops within about a second in any phase (the current rclone call is stopped with `job/stop`). `cancelRequested` is true until it stops.
- **Final status**: `succeeded` (mismatches alone don't fail a job), `failed` (any file error, or a failed preflight/listing), `cancelled`.
- **Notes**: while running, `note` explains waits that progress can't show: rclone's `lastError` while it retries; "B2 has listed N entries so far" after 3 s of listing; rclone pre-reading a file over 200 MB to compute its SHA-1 before uploading; no response from B2 for 15+ s.
- **Restart**: jobs left `queued` or `running` by a previous process are marked `failed` ("Interrupted by an app restart") at startup.

Large files: for files over B2's 200 MB cutoff, rclone uploads in parts and stores the whole-file SHA-1 as `large_file_sha1`, which it computes by reading the file once before sending any bytes (`src.Hash(SHA1)` in rclone's B2 backend).

---

## 5. Data model (SQLite)

Created by Flyway migration `backend/src/main/resources/db/migration/V1__file_state_and_sync_runs.sql`. Consoles and games aren't stored; they come from the scan. Times are epoch milliseconds.

```sql
CREATE TABLE file_state (
    console           TEXT    NOT NULL,
    rel_path          TEXT    NOT NULL,
    local_size        INTEGER,          -- hash cache key...
    local_mtime       INTEGER,          -- ...valid while size and mtime match
    local_sha1        TEXT,
    remote_checked_at INTEGER,          -- last B2 check of this path
    remote_size       INTEGER,          -- NULL = not in B2 at that check
    remote_sha1       TEXT,
    last_verified_at  INTEGER,
    last_uploaded_at  INTEGER,
    PRIMARY KEY (console, rel_path)
);

CREATE TABLE sync_runs (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    console TEXT NOT NULL, path TEXT, action TEXT NOT NULL, status TEXT NOT NULL,
    created_at INTEGER NOT NULL, started_at INTEGER, finished_at INTEGER,
    files_total INTEGER NOT NULL DEFAULT 0, files_done INTEGER NOT NULL DEFAULT 0,
    bytes_total INTEGER NOT NULL DEFAULT 0, bytes_done INTEGER NOT NULL DEFAULT 0,
    uploaded INTEGER NOT NULL DEFAULT 0, verified INTEGER NOT NULL DEFAULT 0,
    mismatched INTEGER NOT NULL DEFAULT 0, not_synced INTEGER NOT NULL DEFAULT 0,
    remote_only INTEGER NOT NULL DEFAULT 0,
    message TEXT,
    errors TEXT                         -- one "path<TAB>message" per line, max 500
    -- V2 adds: hidden INTEGER NOT NULL DEFAULT 0  (set by "Clear recent jobs")
);
CREATE INDEX sync_runs_console_finished ON sync_runs (console, finished_at);
```

Live progress fields (`currentFile`, `phase`, `speed`, `note`, `cancelRequested`) exist only in memory while a job is active.

---

## 6. REST API

Base path `/api`, JSON only, no authentication (see README). nginx forwards `/api/` to `backend:8080`. Times are ISO-8601 UTC strings; sizes are bytes.

**IDs:** console and game `id`s are assigned by the scanner and stay stable while the backend runs, but **change after a restart**. Use names and paths for anything durable. Sync run ids are permanent.

**Errors** are returned as `{"status": 409, "message": "..."}`.

### Endpoint map

| Method | Path | Returns | Errors |
|---|---|---|---|
| `GET` | `/api/consoles` | `ConsoleSummary[]` | |
| `GET` | `/api/consoles/{id}` | `ConsoleSummary` | 404 unknown console |
| `GET` | `/api/consoles/{id}/games` | `Game[]` | 404 unknown console |
| `GET` | `/api/games/{id}/files` | `GameFile[]` | 404 unknown game |
| `POST` | `/api/scan` | `ScanResult` of a new scan | |
| `GET` | `/api/scan` | `ScanResult` of the latest scan | |
| `POST` | `/api/sync-runs` | `202` + `SyncRun` (queued) | 400 bad action/path, 404 unknown console/path, 409 overlap |
| `GET` | `/api/sync-runs?recent=10` | `SyncRun[]`: active jobs in queue order, then up to `recent` (0 to 100) finished ones, newest first | |
| `POST` | `/api/sync-runs/clear-finished` | `204`. Hides all finished jobs from the recent list (rows are kept; queued and running jobs are untouched) | |
| `GET` | `/api/sync-runs/{id}` | `SyncRun` | 404 |
| `POST` | `/api/sync-runs/{id}/cancel` | `SyncRun` (unchanged if already finished) | 404 |
| `GET` | `/api/status` | `Status` | |

### Request: start a job

```json
POST /api/sync-runs
{ "consoleId": 3, "path": "Sample Explorer", "action": "upload" }
```

`path`: omit or `null` for the whole console; otherwise a game's `relPath` or a file's `relPath` from the API. `action`: `"verify"` or `"upload"`.

### Response shapes

`StatusCounts`, keyed by status:

```json
{ "mismatch": 0, "not_synced": 2, "unchecked": 0, "remote_only": 0, "verified": 13 }
```

`ConsoleSummary`:

```json
{
  "id": 1, "name": "3ds", "path": "/data/3ds", "gameDepth": 2,
  "lastSyncAt": "2026-10-26T19:01:23Z", "lastSyncStatus": "succeeded",
  "gameCount": 5, "fileCount": 6, "sizeBytes": 21504,
  "statusCounts": { ... }, "fileStatusCounts": { ... },
  "groups": [
    { "path": "USA", "gameCount": 3, "fileCount": 3, "sizeBytes": 12288,
      "statusCounts": { ... }, "fileStatusCounts": { ... } }
  ]
}
```

`lastSyncAt`/`lastSyncStatus` come from the latest finished whole-console job. `statusCounts` counts games; `fileStatusCounts` counts files.

`Game`:

```json
{
  "id": 12, "consoleId": 1, "name": "Sample Monsters", "relPath": "Europe/Sample Monsters",
  "group": "Europe", "folder": true, "fileCount": 2, "sizeBytes": 4608,
  "status": "not_synced", "fileStatusCounts": { ... },
  "lastVerifiedAt": null, "lastUploadedAt": "2026-10-26T18:55:00Z"
}
```

`GameFile`:

```json
{
  "relPath": "Europe/Sample Monsters/game.cia", "sizeBytes": 4096,
  "modifiedAt": "2026-10-20T10:00:00Z", "status": "verified",
  "localSha1": "55ca6286e3e4f4fba5d0448333fa99fc5a404a73",
  "remoteSha1": "55ca6286e3e4f4fba5d0448333fa99fc5a404a73",
  "lastVerifiedAt": "2026-10-26T19:00:00Z", "lastUploadedAt": "2026-10-26T18:59:58Z"
}
```

`modifiedAt` is null for a file that exists only in B2. `localSha1` is null until the file is hashed, or if it changed since.

`ScanResult`:

```json
{
  "scannedAt": "2026-10-26T18:05:09Z", "durationMs": 4, "initial": false,
  "consoleCount": 5, "gameCount": 18, "fileCount": 27,
  "addedConsoles": ["n64"], "removedConsoles": [],
  "addedGames": ["n64/Sample Quest.z64"], "removedGames": ["ps2/Sample Fighter.chd"],
  "changedGames": ["gamecube/Sample Garden"]
}
```

Games are named `console/relPath`. `initial` is true for the first scan after startup (change lists empty).

`SyncRun`:

```json
{
  "id": 7, "console": "ps2", "path": null, "action": "upload", "status": "running",
  "createdAt": "...", "startedAt": "...", "finishedAt": null,
  "filesTotal": 6, "filesDone": 2, "bytesTotal": 120000000, "bytesDone": 69000000,
  "currentFile": "Sample Puzzle.chd", "phase": "uploading", "speed": 9437184,
  "note": null, "cancelRequested": false,
  "uploaded": 1, "verified": 2, "mismatched": 0, "notSynced": 0, "remoteOnly": 0,
  "message": null,
  "issues": [ { "path": "Sample Fighter.chd", "message": "Mismatch: SHA-1 is ... locally but ... in B2" } ]
}
```

`status`: `queued`, `running`, `succeeded`, `failed`, `cancelled`. `phase`: `listing`, `hashing`, `uploading`, `verifying` or null. `bytesTotal` counts bytes to hash plus bytes to upload. `message` is the summary when finished (e.g. `"5 uploaded, 6 verified"`) or the failure reason.

`Status`:

```json
{ "rcloneOk": false, "rcloneProblem": "rclone.conf has no remote named \"b2\" (RCLONE_REMOTE). It defines: myb2." }
```

`rcloneProblem` is a plain-language description of: B2 not configured, rclone unreachable, `rclone.conf` mounted as a directory, wrong RC credentials, or the remote missing from the config.

---

## 7. rclone mapping

The backend talks to `rclone rcd` over HTTP (`POST http://rclone:5572/<path>`, basic auth `RC_USER`/`RC_PASS`). Every operation except `config/listremotes` runs as an rclone background job: it is started with `_async: true` and its own `_group`, then polled with `job/status` and `core/stats` (every 100 ms for the first 5 polls, then every 500 ms). That lets every call be cancelled and report bytes, speed, entries listed and retry errors.

| App operation | rclone RC call | Parameters |
|---|---|---|
| Preflight, `GET /api/status` | `config/listremotes` | none; checks `remotes` contains `RCLONE_REMOTE` |
| List a console or game folder in B2 | `operations/list` | `fs: "<remote>:<bucket>[/<prefix>]/<console>"`, `remote: "<dir>"` (`""` for the console), `opt: {recurse: true, filesOnly: true, showHash: true, hashTypes: ["sha1"], noMimeType: true, noModTime: true}`. "directory not found" is treated as empty |
| Look up one file in B2 (file scope; after each upload) | `operations/stat` | `fs`, `remote: "<relPath>"`, `opt: {showHash: true, hashTypes: ["sha1"], noMimeType: true}` |
| Upload one file | `operations/copyfile` | `srcFs: "<RCLONE_GAMES_ROOT>/<console>"`, `srcRemote: "<relPath>"`, `dstFs: <fs>`, `dstRemote: "<relPath>"`, `_config: {Immutable: true}` |
| Wait for a job | `job/status` | `jobid`; result in `output` once `finished`; `error` if not `success` |
| Progress | `core/stats` | `group`; uses `bytes`, `speed`, `listed`, `errors`, `lastError` |
| Cancel | `job/stop` | `jobid` |
| Clean up | `core/stats-delete` | `group` |

Paths in `operations/list` results are relative to `fs` (the console folder).

---

## 8. CI and releases

| Workflow | Trigger | Steps |
|---|---|---|
| `.github/workflows/ci.yml` | pull requests, `workflow_call`, manual | Backend `mvn -B verify` on Java 25; frontend `npm ci`, `npm run lint`, `npm run build`; build both images; start the stack from them and run `.github/ci/smoke-test.sh` |
| `.github/workflows/release.yml` | push to `main`, `vX.Y.Z` tags, manual | Runs `ci.yml`, then builds and pushes `ghcr.io/<owner>/<repo>-api` and `-ui` with `GITHUB_TOKEN` |
| `.github/dependabot.yml` | weekly (Monday, America/Chicago) | Update PRs for Maven (`/backend`), npm (`/frontend`), Docker base images (both Dockerfiles) and GitHub Actions; minor and patch updates grouped per ecosystem. Each PR runs `ci.yml` |

Release tags: `latest` (main), `sha-<short>` (every build), `X.Y.Z` and `X.Y` (version tags). Images carry the `org.opencontainers.image.source` label, which links the packages to the repository.

The smoke test runs the real compose file plus `.github/ci/docker-compose.ci.yaml` (a folder standing in for the bucket via an rclone `alias` remote) against data from `scripts/make-test-games.sh`, and checks:
- the UI and API through nginx
- only nginx publishes a port
- the backend runs as uid 10001 with a read-only games mount
- the scan finds 5 consoles, with 3DS groups
- a file upload is verified by SHA-1
- console verify counts are correct
- a corrupted backup is reported and not overwritten, while missing files are uploaded

---

## 9. Repository layout

```
gamevault/
├── README.md                     # purpose, legal notice, setup, roadmap
├── SPECS.md                      # this file
├── LICENSE.md                    # PolyForm Noncommercial 1.0.0
├── docker-compose.yaml           # frontend + backend + rclone on one network
├── .env.example
├── scripts/make-test-games.sh    # dummy games folder for local testing
├── .github/
│   ├── workflows/ci.yml          # PR checks + stack smoke test
│   ├── workflows/release.yml     # publish -api/-ui images to GHCR
│   ├── dependabot.yml            # weekly updates: Maven, npm, Docker, Actions
│   └── ci/                       # smoke test script and compose override
├── backend/                      # Spring Boot (Java 25)
│   ├── Dockerfile
│   ├── pom.xml
│   └── src/main/
│       ├── java/io/gamevault/
│       │   ├── api/              # REST controllers, error handler
│       │   ├── model/            # API records: consoles, games, files, statuses
│       │   ├── scan/             # folder walk, game layout, inventory
│       │   └── sync/             # jobs, hashing, rclone client, SQLite repositories
│       └── resources/
│           ├── application.properties
│           └── db/migration/     # Flyway SQL
└── frontend/                     # React + Vite + TypeScript, served by nginx
    ├── Dockerfile
    ├── nginx.conf                # static files, /api proxy, Cloudflare real IP
    └── src/                      # pages (consoles, games), components, API client
```
