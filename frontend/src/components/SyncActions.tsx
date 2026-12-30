import { useState } from 'react'
import { coveringRun, useRuns, useStartRun } from '../sync'

// Verify / Upload buttons for a console (path null), a game, or a file.
// While a job covers this item the buttons are replaced by its state.
export default function SyncActions({
  consoleId,
  console,
  path,
  canUpload = true,
  confirmUpload,
  large = false,
}: {
  consoleId: number
  console: string
  path: string | null
  canUpload?: boolean
  confirmUpload?: string // ask before uploading (used for whole consoles)
  large?: boolean
}) {
  const runs = useRuns()
  const start = useStartRun()
  const [error, setError] = useState<string | null>(null)
  const busy = coveringRun(runs.data, console, path)

  const run = (action: 'verify' | 'upload') => {
    if (action === 'upload' && confirmUpload && !window.confirm(confirmUpload)) return
    setError(null)
    start.mutate(
      { consoleId, path, action },
      { onError: (e) => setError(e.message) },
    )
  }

  if (busy) {
    return (
      <span className={`sync-actions ${large ? 'sync-large' : ''}`}>
        <span className={`job-chip job-${busy.status}`}>
          {busy.status === 'running' ? '▶ ' : '… '}
          {busy.action === 'upload' ? 'Uploading' : 'Verifying'}
          {busy.status === 'queued' ? ' (queued)' : ''}
        </span>
      </span>
    )
  }

  return (
    <span className={`sync-actions ${large ? 'sync-large' : ''}`}>
      <button
        type="button"
        className="action-button action-verify"
        onClick={() => run('verify')}
        disabled={start.isPending}
        title="Hash local files and compare SHA-1s with B2. Never uploads."
      >
        ✓ Verify
      </button>
      {canUpload && (
        <button
          type="button"
          className="action-button action-upload"
          onClick={() => run('upload')}
          disabled={start.isPending}
          title="Upload files missing from B2, then verify. Never overwrites."
        >
          ↑ Upload
        </button>
      )}
      {error && (
        <span className="action-error" role="alert">
          {error}
        </span>
      )}
    </span>
  )
}
