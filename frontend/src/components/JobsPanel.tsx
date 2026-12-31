import { isActive, type SyncRun } from '../api'
import { formatAgo, formatDate, formatSize, formatSpeed, plural } from '../format'
import { describeRun, useCancelRun, useClearFinishedRuns, useRuns } from '../sync'

// Queued and running verify/upload jobs with live progress, plus recent results
export default function JobsPanel() {
  const { data } = useRuns()
  const clear = useClearFinishedRuns()
  if (!data || data.length === 0) return null

  const active = data.filter(isActive)
  const recent = data.filter((r) => !isActive(r))

  return (
    <section className="jobs" aria-label="Sync jobs">
      {active.map((run) => (
        <ActiveJob key={run.id} run={run} />
      ))}
      {recent.length > 0 && (
        <details className="recent-jobs" open={active.length === 0 && recent[0]?.status !== 'succeeded'}>
          <summary>
            Recent jobs <span className="recent-hint">({recent.length})</span>
          </summary>
          <ul>
            {recent.map((run) => (
              <FinishedJob key={run.id} run={run} />
            ))}
          </ul>
          <button type="button" className="job-clear" onClick={() => clear.mutate()} disabled={clear.isPending}>
            Clear recent jobs
          </button>
          {clear.error && <p className="job-note job-note-error">Couldn't clear: {clear.error.message}</p>}
        </details>
      )}
    </section>
  )
}

function ActiveJob({ run }: { run: SyncRun }) {
  const cancel = useCancelRun()
  const percent = run.bytesTotal > 0 ? Math.floor((run.bytesDone / run.bytesTotal) * 100) : 0

  return (
    <div className={`job job-active job-${run.status}`}>
      <div className="job-head">
        <span className="job-title">{describeRun(run)}</span>
        <button
          type="button"
          className="job-cancel"
          onClick={() => cancel.mutate(run.id)}
          disabled={cancel.isPending || run.cancelRequested}
        >
          {run.cancelRequested ? 'Cancelling…' : '✕ Cancel'}
        </button>
      </div>
      {run.status === 'queued' ? (
        <p className="job-detail">Waiting for the current job to finish…</p>
      ) : (
        <>
          <div className="progress" role="progressbar" aria-valuenow={percent} aria-valuemin={0} aria-valuemax={100}>
            <span style={{ width: `${percent}%` }} />
          </div>
          <p className="job-detail">
            {percent}% · {run.filesDone}/{plural(run.filesTotal, 'file')} · {formatSize(run.bytesDone)} of{' '}
            {formatSize(run.bytesTotal)}
            {run.speed > 0 && <> · {formatSpeed(run.speed)}</>}
          </p>
          {run.phase && (
            <p className="job-detail job-current">
              <span className="job-phase">{run.phase}</span> {run.currentFile ?? ''}
            </p>
          )}
          {run.note && <p className="job-note">{run.note}</p>}
          {cancel.error && <p className="job-note job-note-error">Couldn't cancel: {cancel.error.message}</p>}
          {run.issues.length > 0 && <Issues run={run} />}
        </>
      )}
    </div>
  )
}

function FinishedJob({ run }: { run: SyncRun }) {
  return (
    <li className={`job job-${run.status}`}>
      <div className="job-head">
        <span className="job-title">{describeRun(run)}</span>
        <span className={`job-chip job-${run.status}`}>{run.status}</span>
      </div>
      <p className="job-detail" title={formatDate(run.finishedAt)}>
        {formatAgo(run.finishedAt)}
        {run.message ? ` · ${run.message}` : ''}
      </p>
      {run.issues.length > 0 && <Issues run={run} />}
    </li>
  )
}

function Issues({ run }: { run: SyncRun }) {
  return (
    <details className="issues">
      <summary>{plural(run.issues.length, 'problem')}</summary>
      <ul>
        {run.issues.map((issue) => (
          <li key={issue.path + issue.message}>
            <strong>{issue.path}</strong>: {issue.message}
          </li>
        ))}
      </ul>
    </details>
  )
}
