import type { GameStatus } from '../api'
import { STATUS_INFO } from '../format'

export default function StatusBadge({ status }: { status: GameStatus }) {
  const info = STATUS_INFO[status]
  return (
    <span className={`badge badge-${status}`} title={info.help}>
      <span aria-hidden="true">{info.icon}</span> {info.label}
    </span>
  )
}
