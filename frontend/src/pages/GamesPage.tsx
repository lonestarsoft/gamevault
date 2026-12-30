import { useQuery } from '@tanstack/react-query'
import { Fragment, useState, type CSSProperties } from 'react'
import {
  ApiError,
  fetchConsole,
  fetchFiles,
  fetchGames,
  type ConsoleSummary,
  type Game,
  type GroupSummary,
} from '../api'
import { LoadError, Loading } from '../components/Loading'
import StatusBadge from '../components/StatusBadge'
import StatusBar from '../components/StatusBar'
import StatusCounts from '../components/StatusCounts'
import SyncActions from '../components/SyncActions'
import {
  consoleColor,
  formatAgo,
  formatDate,
  formatSize,
  plural,
  STATUSES,
  STATUS_INFO,
} from '../format'

export default function GamesPage({ consoleId }: { consoleId: number }) {
  const consoleQuery = useQuery({
    queryKey: ['console', consoleId],
    queryFn: () => fetchConsole(consoleId),
  })
  const gamesQuery = useQuery({
    queryKey: ['games', consoleId],
    queryFn: () => fetchGames(consoleId),
  })

  const c = consoleQuery.data
  const error = consoleQuery.error ?? gamesQuery.error
  const games = gamesQuery.data
  // A rescan can remove the console that is open
  const gone = error instanceof ApiError && error.status === 404

  return (
    <div style={c ? ({ '--accent': consoleColor(c.name) } as CSSProperties) : undefined}>
      <a href="#/" className="back-link">
        ◀ Back
      </a>

      {gone && <p className="message">This console is no longer in the games folder.</p>}
      {error && !gone && <LoadError error={error} />}
      {!error && (consoleQuery.isPending || gamesQuery.isPending) && <Loading />}

      {c && !gone && (
        <>
          <h1 className="page-title console-title">
            {c.name}
            <span className="console-path">{c.path}</span>
          </h1>
          <p className="console-meta" title={formatDate(c.lastSyncAt)}>
            {plural(c.gameCount, 'game')} · {plural(c.fileCount, 'file')} · {formatSize(c.sizeBytes)} · Last
            full sync {c.lastSyncAt ? formatAgo(c.lastSyncAt) : 'never'}
            {c.lastSyncStatus === 'failed' && <span className="sync-failed"> (failed)</span>}
          </p>
          <div className="console-actions">
            <SyncActions
              consoleId={c.id}
              console={c.name}
              path={null}
              large
              confirmUpload={`Upload every file in "${c.name}" that isn't in B2 yet?\n\nThis console has ${plural(c.fileCount, 'file')} (${formatSize(c.sizeBytes)}). Files already in B2 are only verified, never re-uploaded.`}
            />
          </div>

          <ul className="stat-tiles">
            {STATUSES.map((s) => (
              <li key={s} className={`stat-tile stat-${s}`}>
                <span className="stat-value">{c.statusCounts[s]}</span>
                <span className="stat-label">
                  {STATUS_INFO[s].icon} {STATUS_INFO[s].label}
                </span>
                <span className="stat-help">
                  {plural(c.fileStatusCounts[s], 'file')} · {STATUS_INFO[s].help}
                </span>
              </li>
            ))}
          </ul>
        </>
      )}

      {c && games && !gone && c.groups.length === 0 && <GameTable console={c} games={games} />}

      {c && games && !gone && c.groups.length > 0 && (
        <>
          {/* Games sitting above group level (loose files), if any */}
          {games.some((g) => g.group === null) && (
            <GameTable console={c} games={games.filter((g) => g.group === null)} />
          )}
          {c.groups.map((group) => (
            <GroupSection
              key={group.path}
              console={c}
              group={group}
              games={games.filter((g) => g.group === group.path)}
            />
          ))}
        </>
      )}
    </div>
  )
}

function GroupSection({
  console,
  group,
  games,
}: {
  console: ConsoleSummary
  group: GroupSummary
  games: Game[]
}) {
  return (
    <section className="group">
      <header className="group-header">
        <h2 className="group-title">📁 {group.path}</h2>
        <span className="group-meta">
          {plural(group.gameCount, 'game')} · {plural(group.fileCount, 'file')} ·{' '}
          {formatSize(group.sizeBytes)}
        </span>
        <span className="count-row">
          <span className="count-label">Games</span>
          <StatusCounts counts={group.statusCounts} />
          <span className="count-label">Files</span>
          <StatusCounts counts={group.fileStatusCounts} />
        </span>
        <StatusBar counts={group.statusCounts} total={group.gameCount} />
      </header>
      <GameTable console={console} games={games} />
    </section>
  )
}

function GameTable({ console, games }: { console: ConsoleSummary; games: Game[] }) {
  const [open, setOpen] = useState<Set<number>>(new Set())
  const toggle = (id: number) =>
    setOpen((prev) => {
      const next = new Set(prev)
      if (!next.delete(id)) next.add(id)
      return next
    })

  return (
    <div className="table-wrap">
      <table className="game-table">
        <thead>
          <tr>
            <th>Game</th>
            <th>Status</th>
            <th>Files</th>
            <th className="num">Size</th>
            <th>Last verified</th>
            <th>Last uploaded</th>
            <th>Actions</th>
          </tr>
        </thead>
        <tbody>
          {games.map((g) => (
            <Fragment key={g.id}>
              <tr className={open.has(g.id) ? 'row-open' : undefined}>
                <td className="game-name">
                  {g.folder ? (
                    <button
                      type="button"
                      className="expand"
                      aria-expanded={open.has(g.id)}
                      onClick={() => toggle(g.id)}
                    >
                      <span aria-hidden="true">{open.has(g.id) ? '▼' : '▶'}</span> {g.name}
                    </button>
                  ) : (
                    g.name
                  )}
                </td>
                <td>
                  <StatusBadge status={g.status} />
                </td>
                <td>
                  <span className="files-cell">
                    {g.fileCount}
                    {g.fileCount > 1 && <StatusCounts counts={g.fileStatusCounts} />}
                  </span>
                </td>
                <td className="num">{formatSize(g.sizeBytes)}</td>
                <td title={formatDate(g.lastVerifiedAt)}>{formatAgo(g.lastVerifiedAt)}</td>
                <td title={formatDate(g.lastUploadedAt)}>{formatAgo(g.lastUploadedAt)}</td>
                <td>
                  <SyncActions
                    consoleId={console.id}
                    console={console.name}
                    path={g.relPath}
                    canUpload={g.status !== 'remote_only'}
                  />
                </td>
              </tr>
              {open.has(g.id) && <FileRows console={console} game={g} />}
            </Fragment>
          ))}
        </tbody>
      </table>
    </div>
  )
}

function FileRows({ console, game }: { console: ConsoleSummary; game: Game }) {
  const { data, error } = useQuery({
    queryKey: ['files', game.id],
    queryFn: () => fetchFiles(game.id),
  })

  if (error || !data) {
    return (
      <tr className="file-row">
        <td colSpan={7}>{error ? `Couldn't load files: ${error.message}` : 'Loading…'}</td>
      </tr>
    )
  }

  return data.map((f) => (
    <tr key={f.relPath} className="file-row">
      {/* Show the path inside the game folder */}
      <td className="file-name" title={sha1Title(f.localSha1, f.remoteSha1)}>
        {f.relPath.slice(game.relPath.length + 1)}
      </td>
      <td>
        <StatusBadge status={f.status} />
      </td>
      <td />
      <td className="num">{formatSize(f.sizeBytes)}</td>
      <td title={formatDate(f.lastVerifiedAt)}>{formatAgo(f.lastVerifiedAt)}</td>
      <td title={formatDate(f.lastUploadedAt)}>{formatAgo(f.lastUploadedAt)}</td>
      <td>
        <SyncActions
          consoleId={console.id}
          console={console.name}
          path={f.relPath}
          canUpload={f.status !== 'remote_only'}
        />
      </td>
    </tr>
  ))
}

function sha1Title(local: string | null, remote: string | null) {
  return `Local SHA-1: ${local ?? 'not hashed yet'}\nB2 SHA-1: ${remote ?? 'not in B2 / not checked'}`
}
