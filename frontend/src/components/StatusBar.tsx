import type { GameStatus } from '../api'
import { STATUSES, STATUS_INFO } from '../format'

// Segmented "health bar" showing the share of games in each status
export default function StatusBar({
  counts,
  total,
}: {
  counts: Record<GameStatus, number>
  total: number
}) {
  return (
    <div className="status-bar" role="img" aria-label={describe(counts)}>
      {STATUSES.filter((s) => counts[s] > 0).map((s) => (
        <span
          key={s}
          className={`seg seg-${s}`}
          style={{ flexGrow: counts[s] / Math.max(total, 1) }}
        />
      ))}
    </div>
  )
}

function describe(counts: Record<GameStatus, number>) {
  return STATUSES.map((s) => `${counts[s]} ${STATUS_INFO[s].label}`).join(', ')
}
