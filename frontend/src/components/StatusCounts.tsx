import type { StatusCounts as Counts } from '../api'
import { STATUSES, STATUS_INFO } from '../format'

// Compact "★ 3  ▲ 1" line; zero counts are left out
export default function StatusCounts({ counts }: { counts: Counts }) {
  return (
    <span className="mini-counts">
      {STATUSES.filter((s) => counts[s] > 0).map((s) => (
        <span key={s} className={`mini mini-${s}`} title={STATUS_INFO[s].label}>
          {STATUS_INFO[s].icon} {counts[s]}
        </span>
      ))}
    </span>
  )
}
