import { Routes, Route, NavLink, useLocation } from 'react-router-dom'
import BenchmarkPage      from './pages/BenchmarkPage'
import QueryPage          from './pages/QueryPage'
import StatsPage          from './pages/StatsPage'
import TreeVisualizerPage from './pages/TreeVisualizerPage'
import WalReplayPage      from './pages/WalReplayPage'
import HeatmapPage        from './pages/HeatmapPage'
import ChaosPage          from './pages/ChaosPage'
import ReplPage           from './pages/ReplPage'
import { Activity, Terminal, BarChart2, GitBranch, FileText, Layers, Zap, Code2, Database } from 'lucide-react'

const NAV_ITEMS = [
  { to: '/benchmark', icon: Activity,   label: 'Benchmark' },
  { to: '/query',     icon: Terminal,   label: 'Query' },
  { to: '/tree',      icon: GitBranch,  label: 'Tree' },
  { to: '/stats',     icon: BarChart2,  label: 'Stats' },
  { to: '/repl',      icon: Code2,      label: 'REPL' },
  { to: '/wal',       icon: FileText,   label: 'WAL Replay' },
  { to: '/heatmap',   icon: Layers,     label: 'Heatmap' },
  { to: '/chaos',     icon: Zap,        label: 'Chaos' },
]

export default function App() {
  const location = useLocation()
  const current = NAV_ITEMS.find(n => location.pathname.startsWith(n.to))

  return (
    <div style={{ minHeight: '100vh', display: 'flex', flexDirection: 'column' }}>
      {/* ── Top Bar ─────────────────────────────────────────── */}
      <header style={{
        background: 'rgba(6,13,26,0.92)',
        borderBottom: '1px solid var(--border)',
        backdropFilter: 'blur(12px)',
        position: 'sticky', top: 0, zIndex: 100,
      }}>
        {/* Brand bar */}
        <div style={{
          display: 'flex', alignItems: 'center', gap: 12,
          padding: '10px 24px',
          borderBottom: '1px solid var(--divider)',
        }}>
          <div style={{ display: 'flex', alignItems: 'center', gap: 10 }}>
            <div style={{
              width: 32, height: 32, borderRadius: 8,
              background: 'linear-gradient(135deg, #001a2e, #003355)',
              border: '1px solid var(--accent)',
              display: 'flex', alignItems: 'center', justifyContent: 'center',
              boxShadow: '0 0 12px rgba(0,212,255,0.3)',
            }}>
              <Database size={16} color="var(--accent)" />
            </div>
            <div>
              <div style={{ fontWeight: 700, fontSize: 15, letterSpacing: '-0.01em', color: 'var(--text-primary)' }}>
                B+ Tree Engine
              </div>
              <div style={{ fontSize: 10, color: 'var(--text-muted)', letterSpacing: '0.05em', fontFamily: 'JetBrains Mono, monospace' }}>
                Storage Engine · Java / Spring
              </div>
            </div>
          </div>

          <div style={{ flex: 1 }} />

          {/* Status indicators */}
          <div style={{ display: 'flex', alignItems: 'center', gap: 16 }}>
            <div style={{ display: 'flex', alignItems: 'center', gap: 6, fontSize: 11, color: 'var(--text-muted)' }}>
              <span className="dot-live" />
              <span style={{ fontFamily: 'JetBrains Mono, monospace' }}>Engine Online</span>
            </div>
            <span className="badge badge-cyan">v2.0.0</span>
          </div>
        </div>

        {/* Nav bar */}
        <nav style={{ display: 'flex', alignItems: 'center', gap: 2, padding: '0 20px', overflowX: 'auto' }}>
          {NAV_ITEMS.map(({ to, icon: Icon, label }) => (
            <NavLink key={to} to={to}
              style={({ isActive }) => ({
                display: 'flex', alignItems: 'center', gap: 6,
                padding: '10px 14px',
                fontSize: 12,
                fontWeight: 500,
                color: isActive ? 'var(--accent)' : 'var(--text-muted)',
                textDecoration: 'none',
                borderBottom: isActive ? '2px solid var(--accent)' : '2px solid transparent',
                transition: 'color 0.15s',
                whiteSpace: 'nowrap',
              })}>
              {({ isActive }) => (
                <>
                  <Icon size={14} color={isActive ? 'var(--accent)' : undefined} />
                  {label}
                </>
              )}
            </NavLink>
          ))}
        </nav>
      </header>

      {/* ── Page content ────────────────────────────────────── */}
      <main style={{ flex: 1, padding: '28px 28px', maxWidth: 1400, margin: '0 auto', width: '100%' }}>
        {/* Breadcrumb */}
        {current && (
          <div style={{ display: 'flex', alignItems: 'center', gap: 8, marginBottom: 20 }}>
            <span style={{ fontSize: 11, color: 'var(--text-dim)', fontFamily: 'JetBrains Mono, monospace' }}>B+ Tree Engine</span>
            <span style={{ color: 'var(--text-dim)', fontSize: 11 }}>/</span>
            <span style={{ fontSize: 11, color: 'var(--accent)', fontFamily: 'JetBrains Mono, monospace' }}>{current.label}</span>
          </div>
        )}

        <div className="animate-fade-in">
          <Routes>
            <Route path="/"          element={<BenchmarkPage />} />
            <Route path="/benchmark" element={<BenchmarkPage />} />
            <Route path="/query"     element={<QueryPage />} />
            <Route path="/tree"      element={<TreeVisualizerPage />} />
            <Route path="/stats"     element={<StatsPage />} />
            <Route path="/repl"      element={<ReplPage />} />
            <Route path="/wal"       element={<WalReplayPage />} />
            <Route path="/heatmap"   element={<HeatmapPage />} />
            <Route path="/chaos"     element={<ChaosPage />} />
          </Routes>
        </div>
      </main>

      {/* ── Footer ──────────────────────────────────────────── */}
      <footer style={{
        borderTop: '1px solid var(--divider)',
        padding: '10px 28px',
        display: 'flex', alignItems: 'center', justifyContent: 'space-between',
        fontSize: 10,
        color: 'var(--text-dim)',
        fontFamily: 'JetBrains Mono, monospace',
      }}>
        <span>B+ Tree Storage Engine · Java · Spring Boot · WAL · MVCC</span>
        <span>Built for MLH Hackathon</span>
      </footer>
    </div>
  )
}
