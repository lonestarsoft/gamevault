import { useQuery } from '@tanstack/react-query'
import type { CSSProperties } from 'react'
import { fetchConsoles } from '../api'
import { LoadError, Loading } from '../components/Loading'
import StatusBar from '../components/StatusBar'
import StatusCounts from '../components/StatusCounts'
import { consoleColor, formatAgo, formatDate, formatSize, plural } from '../format'

export default function ConsolesPage() {
  const { data, error, isPending } = useQuery({
    queryKey: ['consoles'],
    queryFn: fetchConsoles,
  })

  return (
    <>
      <h1 className="page-title">
        <span className="cursor">▶</span> Select a console
      </h1>

      {isPending && <Loading />}
      {error && <LoadError error={error} />}
      {data?.length === 0 && (
        <p className="message">No consoles found. Check that GAMES_DIR points at your games folder, then scan for local changes.</p>
      )}

      {data && data.length > 0 && (
        <ul className="console-grid">
          {data.map((c) => {
            return (
              <li key={c.id}>
                <a
                  href={`#/consoles/${c.id}`}
                  className="console-card"
                  style={{ '--accent': consoleColor(c.name) } as CSSProperties}
                >
                  <span className="card-label">
                    <span className="console-name">{c.name}</span>
                  </span>
                  <span className="card-body">
                    <span className="game-count">
                      <strong>{c.gameCount}</strong> games
                    </span>
                    <span className="card-sub">
                      {plural(c.fileCount, 'file')} · {formatSize(c.sizeBytes)}
                    </span>
                    <StatusBar counts={c.statusCounts} total={c.gameCount} />
                    <span className="count-row">
                      <span className="count-label">Games</span>
                      <StatusCounts counts={c.statusCounts} />
                    </span>
                    <span className="count-row">
                      <span className="count-label">Files</span>
                      <StatusCounts counts={c.fileStatusCounts} />
                    </span>
                    <span className="last-sync" title={formatDate(c.lastSyncAt)}>
                      Last sync: {c.lastSyncAt ? formatAgo(c.lastSyncAt) : 'never'}
                      {c.lastSyncStatus === 'failed' && <span className="sync-failed"> (failed)</span>}
                    </span>
                  </span>
                </a>
              </li>
            )
          })}
        </ul>
      )}
    </>
  )
}
