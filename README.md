# GameVault

**Version 1.0** · Coded with [Claude Code](https://claude.com/claude-code) ([how it was built](#how-it-was-built))

> [!IMPORTANT]
> **GameVault is for backup and archival purposes ONLY.**
> It exists to protect copies of games **you legally own** from disk failure and bit rot. It is **not** a tool for piracy, and **the author does not want anyone to use it for piracy or for anything else that violates United States copyright law** (or the copyright law where you live).
> GameVault includes **no** games, ROMs, ISOs, BIOS files, firmware or keys, and it does not download, share, decrypt or circumvent copy protection on anything. It only copies **your own files**, unchanged, into **your own private** cloud storage. You alone are responsible for making sure the files you back up are yours to keep. See [Legal notice and intended use](#legal-notice-and-intended-use).

GameVault is a self-hosted web app that backs up your own game collection to Backblaze B2 and proves the backup is good. It checks every file bit-for-bit by comparing SHA-1 hashes of your local copy with the copy stored in B2.

It's built for a home server holding a large personal library of game archives (CHDs, RVZs, ISOs...) organized in one folder per console. It's meant to handle a terabyte or more without saturating your connection or overwriting a good backup with a bad one.

> **Security notice: GameVault has no authentication.** Anyone who can reach its port can browse your library and start verify and upload jobs. Either run it only on your local network, or put it behind something that keeps unwanted traffic out, such as **Cloudflare Tunnel with a Cloudflare Access policy** that allows only you. Don't expose its port directly to the internet. (Optional built-in login is on the [roadmap](#roadmap).)

---

## What it does

- **Reads your folder layout.** Every folder in your games directory is a console. Each top-level file or folder inside it is a game, so single-file games (`ps2/Sample Adventure.chd`) and multi-file games (`gamecube/Sample Explorer/*.rvz + *.bca`) both work. For consoles that nest games one level deeper (e.g. `3ds/USA/...`), set a per-console depth and the extra level becomes a group.
- **Shows backup status at every level.** Each file is `verified`, `mismatch`, `not_synced`, `remote_only`, or `unchecked`. Games, groups and consoles show an overall status plus per-file counts.
- **Verify** a console, a game, or a single file: re-hash local files and compare with the SHA-1 that B2 stores. Nothing is downloaded and nothing is uploaded.
- **Upload** a console, a game, or a single file: send only what's missing from B2, then confirm each upload by its SHA-1.
- **Never makes things worse.** It never overwrites a file in B2, never deletes anything from B2, and never touches your games folder (it's mounted read-only). A mismatch is reported for you to look at, never "fixed" automatically, because the local copy might be the one that rotted.
- **Easy on your network and disk.** One job runs at a time and the rest queue up. Upload speed can be capped, including on a schedule. There's deliberately no "sync everything" button.
- **Shows what's happening.** Live progress, speed, current file, cancel at any time, the reason for any long wait, and a list of problems per job. Setup problems (wrong rclone config, unknown remote) appear as a banner instead of failing silently.
- **Picks up changes while it runs.** "Scan for local changes" finds new, removed and modified games and consoles without a restart.

## Tech stack

| Part | Technology |
|---|---|
| UI | React 19 + TypeScript + Vite, TanStack Query; retro pixel-art styling |
| Web server | NGINX: serves the UI and proxies `/api` to the backend |
| Backend | Java 25 (Eclipse Temurin) + Spring Boot 4 |
| Database | SQLite (WAL mode) with Flyway migrations, embedded in the backend |
| Backup engine | rclone (`rclone rcd`) talking to Backblaze B2 |
| Packaging | Docker Compose: three containers on one private network; only NGINX is published |
| CI/CD | GitHub Actions: tests and a full-stack smoke test on every PR; images published to GHCR on merge to `main` |

Exact versions, configuration, the data model, the full API map, and how each operation maps to rclone are in **[SPECS.md](SPECS.md)**.

## Requirements

- A Linux server with Docker and Docker Compose (developed for Debian, managed with Portainer).
- Your games folder, one subfolder per console.
- A working `rclone.conf` with a Backblaze B2 remote. Use a B2 application key limited to one bucket, ideally without delete permission; consider turning on bucket versioning or Object Lock.

## Quick start

```bash
git clone https://github.com/<owner>/gamevaultapp.git
cd gamevaultapp
cp .env.example .env
# Edit .env: at least GAMES_DIR, RCLONE_CONF, RCLONE_REMOTE, B2_BUCKET, RC_PASS
docker compose up -d --build
```

Open `http://<server-ip>:8088`. If a red banner appears, it says exactly which setting is wrong.

Tips for a first run:
- `GAMES_DIR` and `RCLONE_CONF` must be **absolute** paths, and `RCLONE_CONF` must point to the **file**, not its folder.
- If a console nests games a level deeper (like `3ds/USA/<game>`), set `GAME_DEPTHS=3ds=2`.
- Start with one small console: upload it, then verify it. Then test one large ISO before committing the whole library. For files over 200 MB, rclone reads the file once to compute its SHA-1 before uploading, so the transfer sits at 0 bytes for a while; the jobs panel says so.

## Deploying with Portainer

Choose one:

1. **Build on the server (Repository method).** *Stacks → Add stack → Repository*, point it at this repo with compose path `docker-compose.yaml`, and enter your `.env` values as stack environment variables. For a private repo, enable Git authentication with a read-only token.
2. **Use the released images.** Every merge to `main` publishes `ghcr.io/<owner>/gamevaultapp-api` and `ghcr.io/<owner>/gamevaultapp-ui`. Set `API_IMAGE`, `UI_IMAGE` (pin a `sha-...` or version tag for repeatable deploys) and `PULL_POLICY=always`. Log the server in to `ghcr.io` with a classic token that has only `read:packages` (*Portainer → Registries*).

To reach it from outside your network, point a Cloudflare Tunnel at `http://<server-ip>:8088` and protect the hostname with Cloudflare Access. Don't port-forward 8088 on your router.

The database lives on the `gamevault-app-data` volume and survives redeploys. Back it up occasionally: losing it doesn't lose your backups, but the SHA-1 cache would have to be rebuilt by re-hashing everything.

## Development

```bash
# Fake games folder covering every layout (writes ./test-games, gitignored)
scripts/make-test-games.sh

# Backend (Java 25 + Maven)
cd backend && GAMES_ROOT=../test-games GAME_DEPTHS=3ds=2 mvn spring-boot:run

# Frontend (Node 22); Vite proxies /api to localhost:8080
cd frontend && npm ci && npm run dev
```

`mvn verify` runs the backend tests. `npm run lint` and `npm run build` check the frontend. CI runs all of these plus a smoke test of the whole Docker stack; see [SPECS.md §8](SPECS.md#8-ci-and-releases).

Dependabot checks for updates every Monday (Maven, npm, the Docker base images and GitHub Actions). Minor and patch updates arrive as one grouped pull request per ecosystem, major updates individually, and each one runs the full CI before you merge it.

## Roadmap

Ideas for future versions, roughly in order of size:

1. **Optional built-in login.** Simple Spring Security authentication (a single user, password hash supplied through the environment) as an extra layer of protection. Off by default. The app will still assume you run it locally or behind Cloudflare; this is defense in depth, not a replacement.
2. **Console metadata file.** An optional, user-supplied file (e.g. `consoles.yaml` next to your games) that maps folder names to display information, so `ps1` can show as *Sony PlayStation* with a maker, a color or an icon. Without the file, consoles keep showing their folder names.
3. **Scheduled verification against bit rot.** Optional periodic Verify jobs (e.g. one console per night, a full pass each month) to catch silent corruption on local disks early. These would use the same one-job-at-a-time queue and respect the bandwidth limits.
4. **Clear recent jobs.** A button to clear finished jobs from the "Recent jobs" panel, with the history kept in the database for a future history page.
5. **Restore from backup.** Copy files from B2 back to local storage: to repair a file reported as a mismatch (bit rot), or to recover games that only exist in B2 now. This needs a writable path for restored files (the games folder is read-only today), checks of the restored file's SHA-1 against B2, and never silently replacing a local file.
6. **Manage files from the app (large).** Rename, move or delete games and files from the UI, applied consistently to local storage and B2. This is the biggest item because it goes against today's safety rules (a read-only games folder, never deleting from B2). It would need a careful design: explicit confirmations, an audit log, and B2 versioning or soft-delete so mistakes can be undone.

## Legal notice and intended use

**GameVault is for backup and archival purposes only.** Its sole purpose is to help you keep a safe, verified, private backup of video games that you legally own, so that a failing hard drive or silent data corruption doesn't destroy a collection you paid for.

- **No piracy.** GameVault is not meant to promote, enable or facilitate piracy, and **the author does not want anyone to use it for piracy or for any purpose that violates United States copyright law** (Title 17 of the U.S. Code, including the anti-circumvention provisions of the DMCA) or the copyright laws of any other country. If that is what you want to do, do not use this software.
- **No game content.** This repository does not contain, link to or distribute any games, ROMs, disc images, BIOS files, firmware, encryption keys or other copyrighted game content, and it never will. Test data is randomly generated bytes with made-up names.
- **No circumvention.** GameVault does not decrypt, crack, modify or circumvent copy protection. It reads files that are already on your disk and copies them, byte for byte, to your own storage.
- **No sharing.** Backups go only to your own private Backblaze B2 bucket. GameVault has no feature for publishing, sharing or downloading games from anyone else.
- **Your responsibility.** You are solely responsible for ensuring that you have the legal right to possess and back up every file you use with GameVault, and that your use complies with the laws where you live. The author accepts no responsibility or liability for how anyone uses this software.
- **Not affiliated.** GameVault is an independent hobby project. It is not affiliated with, endorsed by or sponsored by Nintendo, Sony, Microsoft, Sega or any other company. Console names are used only to describe the folders on your disk, and all trademarks belong to their respective owners.

## How it was built

GameVault was coded with **[Claude Code](https://claude.com/claude-code)**, Anthropic's AI coding agent. The author defined what the app should do, made the design decisions, deployed it on a real home server, and reported problems from real use; Claude Code wrote the code, tests, workflows and documentation, and debugged the issues found along the way. Every change was built and tested before it was committed, but as with any project, review the code yourself before trusting it with data you care about.

## License

GameVault is licensed under the **[PolyForm Noncommercial License 1.0.0](LICENSE.md)**. In plain terms:

- **You may** use, copy, modify and share it **for free**, for personal and other **non-commercial** purposes (hobby use, study, private use; non-profit and educational organizations are also allowed).
- **You may not** sell it, charge for it, offer it as a paid service, or use it for any commercial purpose.
- Anyone you share it with must receive the license and the `Required Notice` line from [LICENSE.md](LICENSE.md).

This is a "source-available" license: the code is public and free to use, but because it restricts commercial use it isn't "open source" in the formal OSI sense. The summary above is for convenience; [LICENSE.md](LICENSE.md) is the binding text.

Using this software under its license does not change the [legal notice](#legal-notice-and-intended-use) above: it is for backing up games you own, and nothing else.
