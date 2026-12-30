import type { GameStatus } from './api'

export const STATUSES: GameStatus[] = [
  'verified',
  'mismatch',
  'not_synced',
  'remote_only',
  'unchecked',
]

export const STATUS_INFO: Record<
  GameStatus,
  { label: string; icon: string; help: string }
> = {
  verified: { label: 'Verified', icon: '★', help: 'Backed up, hashes match' },
  mismatch: { label: 'Mismatch', icon: '✖', help: 'Hashes differ, needs review' },
  not_synced: { label: 'Not synced', icon: '▲', help: 'Local only, not in B2 yet' },
  remote_only: { label: 'Remote only', icon: '☁', help: 'In B2, gone from disk' },
  unchecked: { label: 'Unchecked', icon: '?', help: 'Not compared with B2 yet' },
}

// Accent colors for console cards. A console's color is picked from its folder
// name, so new consoles get a stable color without any per-console setup.
const PALETTE = ['#8b7cff', '#5ad1ff', '#4d7cff', '#ff9f43', '#3ee6a8', '#ff5e8a', '#ffd23f', '#c792ff']

export function consoleColor(name: string) {
  let hash = 0
  for (const ch of name) hash = (hash * 31 + ch.charCodeAt(0)) | 0
  return PALETTE[Math.abs(hash) % PALETTE.length]
}

export function formatSize(bytes: number) {
  if (bytes >= 1024 ** 3) return `${(bytes / 1024 ** 3).toFixed(2)} GB`
  if (bytes >= 1024 ** 2) return `${Math.round(bytes / 1024 ** 2)} MB`
  if (bytes >= 1024) return `${Math.round(bytes / 1024)} KB`
  return `${bytes} B`
}

export function formatSpeed(bytesPerSecond: number) {
  return `${formatSize(bytesPerSecond)}/s`
}

export function formatAgo(iso: string | null) {
  if (!iso) return '—'
  const minutes = Math.floor((Date.now() - new Date(iso).getTime()) / 60000)
  if (minutes < 1) return 'just now'
  if (minutes < 60) return `${minutes}m ago`
  const hours = Math.floor(minutes / 60)
  if (hours < 24) return `${hours}h ago`
  const days = Math.floor(hours / 24)
  return `${days}d ago`
}

export function plural(n: number, word: string) {
  return `${n} ${word}${n === 1 ? '' : 's'}`
}

export function formatDate(iso: string | null) {
  return iso ? new Date(iso).toLocaleString() : undefined
}
