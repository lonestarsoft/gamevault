import { useEffect, useState } from 'react'
import ConnectionBanner from './components/ConnectionBanner'
import JobsPanel from './components/JobsPanel'
import ScanButton from './components/ScanButton'
import ConsolesPage from './pages/ConsolesPage'
import GamesPage from './pages/GamesPage'

// Minimal hash router: "#/" is the console list, "#/consoles/:id" is a console's games
function useHashRoute() {
  const [hash, setHash] = useState(window.location.hash)
  useEffect(() => {
    const onChange = () => {
      setHash(window.location.hash)
      window.scrollTo(0, 0)
    }
    window.addEventListener('hashchange', onChange)
    return () => window.removeEventListener('hashchange', onChange)
  }, [])
  return hash
}

function App() {
  const hash = useHashRoute()
  const match = hash.match(/^#\/consoles\/(\d+)$/)

  return (
    <div className="app">
      <header className="topbar">
        <a href="#/" className="logo">
          <span className="logo-icon" aria-hidden="true" />
          Game<span>Vault</span>
        </a>
        <ScanButton />
      </header>

      <ConnectionBanner />
      <JobsPanel />

      <main>
        {match ? <GamesPage consoleId={Number(match[1])} /> : <ConsolesPage />}
      </main>

      <footer className="footer">
        <p>
          <span className="blink">▮</span> Never sync. Never delete. Always verify.
        </p>
        <p className="footer-legal">
          For backing up and archiving games you own. Not for piracy or any use that violates copyright law.
        </p>
      </footer>
    </div>
  )
}

export default App
