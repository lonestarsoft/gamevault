import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { useEffect, useRef } from 'react'
import { cancelRun, clearFinishedRuns, fetchRuns, isActive, startRun, type SyncAction, type SyncRun } from './api'

// Shared view of verify/upload jobs. Polls every second while any job is queued
// or running, and refreshes console/game data whenever a job finishes.
export function useRuns() {
  const queryClient = useQueryClient()
  const query = useQuery({
    queryKey: ['runs'],
    queryFn: fetchRuns,
    refetchInterval: (q) => (q.state.data?.some(isActive) ? 1000 : 15000),
  })

  const activeIds = useRef<Set<number>>(new Set())
  useEffect(() => {
    if (!query.data) return
    const now = new Set(query.data.filter(isActive).map((r) => r.id))
    const finished = [...activeIds.current].some((id) => !now.has(id))
    activeIds.current = now
    if (finished) {
      queryClient.invalidateQueries({
        predicate: (q) => q.queryKey[0] !== 'runs',
        refetchType: 'all',
      })
    }
  }, [query.data, queryClient])

  return query
}

export function useStartRun() {
  const queryClient = useQueryClient()
  return useMutation({
    mutationFn: ({ consoleId, path, action }: { consoleId: number; path: string | null; action: SyncAction }) =>
      startRun(consoleId, path, action),
    onSuccess: () => queryClient.invalidateQueries({ queryKey: ['runs'] }),
  })
}

export function useCancelRun() {
  const queryClient = useQueryClient()
  return useMutation({
    mutationFn: cancelRun,
    onSuccess: () => queryClient.invalidateQueries({ queryKey: ['runs'] }),
  })
}

export function useClearFinishedRuns() {
  const queryClient = useQueryClient()
  return useMutation({
    mutationFn: clearFinishedRuns,
    onSuccess: () => queryClient.invalidateQueries({ queryKey: ['runs'] }),
  })
}

/** The queued or running job covering this console/path, if any (same overlap rule as the backend). */
export function coveringRun(runs: SyncRun[] | undefined, console: string, path: string | null) {
  return runs?.find(
    (r) =>
      isActive(r) &&
      r.console === console &&
      (r.path === null ||
        path === null ||
        r.path === path ||
        path.startsWith(r.path + '/') ||
        r.path.startsWith(path + '/')),
  )
}

export function describeRun(run: SyncRun) {
  return `${run.action === 'upload' ? 'Upload' : 'Verify'} ${run.console}${run.path ? '/' + run.path : ''}`
}
