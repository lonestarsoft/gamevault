export function Loading() {
  return (
    <p className="message">
      Loading<span className="dots" />
    </p>
  )
}

export function LoadError({ error }: { error: Error }) {
  return (
    <div className="message error">
      <p>Game over! Couldn't reach the backend.</p>
      <p className="error-detail">{error.message}</p>
    </div>
  )
}
