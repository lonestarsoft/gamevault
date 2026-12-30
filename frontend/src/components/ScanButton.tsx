import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { useState } from 'react'
import { ApiError, fetchLastScan, runScan, type ScanResult } from '../api'
import { formatAgo, formatDate, plural } from '../format'

// "Scan for local changes": rescans the games folder, then refreshes every query
export default function ScanButton() {
  const queryClient = useQueryClient()
  const [result, setResult] = useState<ScanResult | null>(null)

  const lastScan = useQuery({ queryKey: ['scan'], queryFn: fetchLastScan })
  const scan = useMutation({
    mutationFn: runScan,
    onSuccess: async (r) => {
      setResult(r)
      // Forget pages that no longer exist (e.g. a removed console), then refetch
      // every other page's data, including pages not on screen
      queryClient.removeQueries({
        predicate: (q) => q.state.error instanceof ApiError && q.state.error.status === 404,
      })
      await queryClient.invalidateQueries({ refetchType: 'all' })
    },
  })

  const scannedAt = lastScan.data?.scannedAt ?? null

  return (
    <div className="scan">
      <div className="scan-row">
        <span className="scan-time" title={formatDate(scannedAt)}>
          {scannedAt ? `Scanned ${formatAgo(scannedAt)}` : ''}
        </span>
        <button
          type="button"
          className="scan-button"
          onClick={() => scan.mutate()}
          disabled={scan.isPending}
        >
          <span aria-hidden="true" className={scan.isPending ? 'spin' : undefined}>
            ⟳
          </span>{' '}
          {scan.isPending ? 'Scanning…' : 'Scan for local changes'}
        </button>
      </div>

      {scan.error && (
        <p className="scan-result scan-error" role="status">
          Scan failed: {scan.error.message}
        </p>
      )}
      {result && !scan.isPending && !scan.error && (
        <ScanSummary result={result} onClose={() => setResult(null)} />
      )}
    </div>
  )
}

function ScanSummary({ result, onClose }: { result: ScanResult; onClose: () => void }) {
  const lines: [string, string[]][] = [
    ['New consoles', result.addedConsoles],
    ['Removed consoles', result.removedConsoles],
    ['New games', result.addedGames],
    ['Removed games', result.removedGames],
    ['Changed games', result.changedGames],
  ]
  const changes = lines.filter(([, items]) => items.length > 0)

  return (
    <div className="scan-result" role="status">
      <button type="button" className="scan-close" onClick={onClose} aria-label="Dismiss">
        ✕
      </button>
      <p className="scan-headline">
        {changes.length === 0 ? 'No changes found.' : 'Changes found!'}{' '}
        <span className="scan-totals">
          {plural(result.consoleCount, 'console')} · {plural(result.gameCount, 'game')} ·{' '}
          {plural(result.fileCount, 'file')} in {result.durationMs} ms
        </span>
      </p>
      {changes.map(([label, items]) => (
        <details key={label}>
          <summary>
            {label}: {items.length}
          </summary>
          <ul>
            {items.map((item) => (
              <li key={item}>{item}</li>
            ))}
          </ul>
        </details>
      ))}
    </div>
  )
}
