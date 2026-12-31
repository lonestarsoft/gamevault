export type GameStatus =
  | 'verified'
  | 'mismatch'
  | 'not_synced'
  | 'remote_only'
  | 'unchecked'

export type StatusCounts = Record<GameStatus, number>

// statusCounts count games; fileStatusCounts count individual files
export interface GroupSummary {
  path: string
  gameCount: number
  fileCount: number
  sizeBytes: number
  statusCounts: StatusCounts
  fileStatusCounts: StatusCounts
}

export interface ConsoleSummary extends Omit<GroupSummary, 'path'> {
  id: number
  name: string
  path: string
  gameDepth: number
  lastSyncAt: string | null
  lastSyncStatus: 'running' | 'succeeded' | 'failed' | 'cancelled' | null
  groups: GroupSummary[]
}

export interface Game {
  id: number
  consoleId: number
  name: string
  relPath: string
  group: string | null
  folder: boolean
  fileCount: number
  sizeBytes: number
  status: GameStatus
  fileStatusCounts: StatusCounts
  lastVerifiedAt: string | null
  lastUploadedAt: string | null
}

export interface GameFile {
  relPath: string
  sizeBytes: number
  modifiedAt: string | null // null when the file only exists in B2
  status: GameStatus
  localSha1: string | null
  remoteSha1: string | null
  lastVerifiedAt: string | null
  lastUploadedAt: string | null
}

export type SyncAction = 'verify' | 'upload'

// A verify or upload job for a console (path null), a game, or a file
export interface SyncRun {
  id: number
  console: string
  path: string | null
  action: SyncAction
  status: 'queued' | 'running' | 'succeeded' | 'failed' | 'cancelled'
  createdAt: string
  startedAt: string | null
  finishedAt: string | null
  filesTotal: number
  filesDone: number
  bytesTotal: number
  bytesDone: number
  currentFile: string | null
  phase: 'listing' | 'hashing' | 'uploading' | 'verifying' | null
  speed: number
  note: string | null // what rclone is doing when progress alone doesn't say (e.g. retrying an error)
  cancelRequested: boolean
  uploaded: number
  verified: number
  mismatched: number
  notSynced: number
  remoteOnly: number
  message: string | null
  issues: { path: string; message: string }[]
}

export const isActive = (run: SyncRun) => run.status === 'queued' || run.status === 'running'

// Result of a scan of the games folder, compared with the scan before it.
// Games are named "console/relPath". `initial` is true for the first scan after startup.
export interface ScanResult {
  scannedAt: string
  durationMs: number
  initial: boolean
  consoleCount: number
  gameCount: number
  fileCount: number
  addedConsoles: string[]
  removedConsoles: string[]
  addedGames: string[]
  removedGames: string[]
  changedGames: string[]
}

export class ApiError extends Error {
  readonly status: number

  constructor(status: number, message: string) {
    super(message)
    this.status = status
  }
}

async function request<T>(path: string, init?: RequestInit): Promise<T> {
  const res = await fetch(path, init)
  if (!res.ok) {
    // The backend explains rejections as {"message": "..."}
    const body = await res.json().catch(() => null)
    throw new ApiError(res.status, body?.message ?? res.statusText)
  }
  if (res.status === 204) return undefined as T
  return res.json() as Promise<T>
}

const postJson = <T,>(path: string, body?: unknown) =>
  request<T>(path, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: body === undefined ? undefined : JSON.stringify(body),
  })

const getJson = <T,>(path: string) => request<T>(path)

export const fetchConsoles = () => getJson<ConsoleSummary[]>('/api/consoles')

export const fetchConsole = (id: number) =>
  getJson<ConsoleSummary>(`/api/consoles/${id}`)

export const fetchGames = (consoleId: number) =>
  getJson<Game[]>(`/api/consoles/${consoleId}/games`)

export const fetchFiles = (gameId: number) =>
  getJson<GameFile[]>(`/api/games/${gameId}/files`)

export interface AppStatus {
  rcloneOk: boolean
  rcloneProblem: string | null
}

export const fetchStatus = () => getJson<AppStatus>('/api/status')

export const fetchLastScan = () => getJson<ScanResult>('/api/scan')

export const runScan = () => postJson<ScanResult>('/api/scan')

export const fetchRuns = () => getJson<SyncRun[]>('/api/sync-runs?recent=8')

export const startRun = (consoleId: number, path: string | null, action: SyncAction) =>
  postJson<SyncRun>('/api/sync-runs', { consoleId, path, action })

export const clearFinishedRuns = () => postJson<void>('/api/sync-runs/clear-finished')

export const cancelRun = (id: number) => postJson<SyncRun>(`/api/sync-runs/${id}/cancel`)
