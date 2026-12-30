import { useQuery } from '@tanstack/react-query'
import { fetchStatus } from '../api'

// Explains B2/rclone setup problems (bad rclone.conf path, unknown remote, ...)
// up front, instead of only when a job fails
export default function ConnectionBanner() {
  const { data } = useQuery({ queryKey: ['status'], queryFn: fetchStatus, refetchInterval: 30000 })
  if (!data || data.rcloneOk) return null

  return (
    <div className="banner" role="alert">
      <span className="banner-title">✖ Can't use B2</span>
      <p>{data.rcloneProblem}</p>
      <p className="banner-hint">Verify and Upload won't work until this is fixed. Local scanning still works.</p>
    </div>
  )
}
