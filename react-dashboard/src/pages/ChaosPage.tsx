import { useState, useEffect, useRef, useCallback } from 'react'
import { Client, IMessage } from '@stomp/stompjs'
import SockJS from 'sockjs-client'
import { Zap, Shield, AlertTriangle, CheckCircle, XCircle, RefreshCw } from 'lucide-react'

interface ChaosEvent {
  phase:       string
  message:     string
  timestampMs: number
  inChaos?:    boolean
  passed?:     boolean
  found?:      number
  lost?:       number
  recoveryMs?: number
  totalRuns?:  number
  totalLoss?:  number
}

interface ChaosStatus {
  inChaos:            boolean
  status:             string
  chaosRuns:          number
  totalDataLoss:      number
  lastRunTimestampMs: number
  lastRecoveryMs:     number
  lastVerified:       number
  lastLost:           number
  lastTimeline:       ChaosEvent[]
}

const PHASE_ICON: Record<string, string> = {
  seeding:       '🌱',
  seeding_done:  '✅',
  flushing:      '💾',
  flushed:       '✅',
  crash:         '💥',
  crash_done:    '💀',
  recovery_start:'🔄',
  recovery_done: '✅',
  verifying:     '🔍',
  verified:      '🎯',
  complete:      '🏁',
  error:         '❌',
}

const PHASE_COLOR: Record<string, string> = {
  seeding:       '#38bdf8',
  seeding_done:  '#34d399',
  flushing:      '#a78bfa',
  flushed:       '#34d399',
  crash:         '#f43f5e',
  crash_done:    '#f87171',
  recovery_start:'#fb923c',
  recovery_done: '#34d399',
  verifying:     '#38bdf8',
  verified:      '#34d399',
  complete:      '#22d3ee',
  error:         '#ef4444',
}

export default function ChaosPage() {
  const [status,   setStatus]   = useState<ChaosStatus | null>(null)
  const [events,   setEvents]   = useState<ChaosEvent[]>([])
  const [running,  setRunning]  = useState(false)
  const [seedKeys, setSeedKeys] = useState(500)
  const [verifyKs, setVerifyKs] = useState(100)
  const [connected,setConnected]= useState(false)
  const [history,  setHistory]  = useState<{ run: number; recoveryMs: number; passed: boolean }[]>([])
  const clientRef  = useRef<Client | null>(null)
  const logRef     = useRef<HTMLDivElement>(null)

  // Poll status
  const fetchStatus = useCallback(async () => {
    try {
      const r = await fetch('/api/chaos/status')
      const s: ChaosStatus = await r.json()
      setStatus(s)
      if (!s.inChaos && running) setRunning(false)
    } catch { /* offline */ }
  }, [running])

  useEffect(() => { fetchStatus() }, [fetchStatus])
  useEffect(() => {
    const id = setInterval(fetchStatus, 2000)
    return () => clearInterval(id)
  }, [fetchStatus])

  // WebSocket for live events
  useEffect(() => {
    const url = `${window.location.protocol}//${window.location.host}/ws`
    const client = new Client({
      webSocketFactory: () => new SockJS(url),
      reconnectDelay: 3000,
      onConnect: () => {
        setConnected(true)
        client.subscribe('/topic/chaos', (msg: IMessage) => {
          const event: ChaosEvent = JSON.parse(msg.body)
          setEvents(prev => [...prev, event])

          if (event.phase === 'complete') {
            setRunning(false)
            if (event.recoveryMs != null) {
              setHistory(h => [...h, {
                run: (event.totalRuns ?? h.length) + 1,
                recoveryMs: event.recoveryMs!,
                passed:     event.passed ?? true,
              }].slice(-20))
            }
          }
          // Auto-scroll log
          setTimeout(() => {
            if (logRef.current) {
              logRef.current.scrollTop = logRef.current.scrollHeight
            }
          }, 50)
        })
      },
      onDisconnect: () => setConnected(false),
    })
    client.activate()
    clientRef.current = client
    return () => { client.deactivate() }
  }, [])

  const injectChaos = async () => {
    setEvents([])
    setRunning(true)
    try {
      await fetch(`/api/chaos/inject?seedKeys=${seedKeys}&verifyKeys=${verifyKs}`, {
        method: 'POST'
      })
    } catch {
      setRunning(false)
    }
  }

  const lastComplete = [...events].reverse().find((e: ChaosEvent) => e.phase === 'complete')
  const isCrashPhase = events.some(e => e.phase === 'crash' || e.phase === 'crash_done') &&
                       !events.some(e => e.phase === 'recovery_done')

  return (
    <div className="flex flex-col gap-6">
      {/* ── Header ──────────────────────────────────────────────── */}
      <div className="flex items-center gap-3">
        <div>
          <h1 style={{ margin: 0, fontSize: 22, fontWeight: 700, letterSpacing: '-0.02em', display: 'flex', alignItems: 'center', gap: 8 }}>
            <Zap size={20} color="var(--danger)" />
            Chaos Engineering
          </h1>
          <p style={{ margin: '4px 0 0', fontSize: 12, color: 'var(--text-muted)' }}>Crash simulation with WAL-based recovery verification</p>
        </div>
        <span className={connected ? 'badge badge-success' : 'badge badge-danger'}>
          {connected ? <><span className="dot-live" /> Live</> : '○ WS Offline'}
        </span>
      </div>

      {/* ── Status KPIs ──────────────────────────────────────────── */}
      {status && (
        <div style={{ display: 'grid', gridTemplateColumns: 'repeat(auto-fit, minmax(150px,1fr))', gap: 12 }}>
          {[
            { label: 'Chaos Runs', value: status.chaosRuns, color: 'var(--purple)' },
            { label: 'Data Loss Events', value: status.totalDataLoss, color: status.totalDataLoss === 0 ? 'var(--success)' : 'var(--danger)' },
            { label: 'Last Recovery', value: status.lastRecoveryMs > 0 ? status.lastRecoveryMs + 'ms' : '—', color: 'var(--warning)' },
            { label: 'Keys Verified', value: status.lastVerified > 0 ? status.lastVerified : '—', color: 'var(--accent)' },
          ].map(({ label, value, color }) => (
            <div key={label} style={{ background: 'var(--bg-card)', border: '1px solid var(--border)', borderRadius: 12, padding: '16px 18px' }}>
              <p className="section-label" style={{ marginBottom: 8 }}>{label}</p>
              <p style={{ margin: 0, fontSize: 28, fontWeight: 700, color, fontFamily: 'JetBrains Mono, monospace' }}>{value}</p>
            </div>
          ))}
        </div>
      )}

      <div style={{ display: "flex", gap: 16 }}>
        {/* ── Control panel ────────────────────────────────────────── */}
        <div style={{ width: 280, display: "flex", flexDirection: "column", gap: 14, flexShrink: 0 }}>
          <div className="rounded-xl p-5"
               style={{ background: 'var(--bg-card)', border: '1px solid var(--border)' }}>
            <p className="text-sm font-bold mb-4 flex items-center gap-2">
              <AlertTriangle size={16} style={{ color: '#f59e0b' }} />
              Chaos Parameters
            </p>

            <div className="flex flex-col gap-3 mb-5">
              <div>
                <label className="text-xs mb-1 block" style={{ color: 'var(--text-muted)' }}>
                  Keys to seed before crash
                </label>
                <input type="number" value={seedKeys} min={10} max={5000}
                       onChange={e => setSeedKeys(Number(e.target.value))}
                       className="input" />
              </div>
              <div>
                <label className="text-xs mb-1 block" style={{ color: 'var(--text-muted)' }}>
                  Keys to verify post-recovery
                </label>
                <input type="number" value={verifyKs} min={1} max={500}
                       onChange={e => setVerifyKs(Number(e.target.value))}
                       className="input" />
              </div>
            </div>

            <button onClick={injectChaos} disabled={running}
              className="btn btn-danger"
              style={{ width: '100%', justifyContent: 'center', padding: '12px', fontSize: 14, animation: running ? 'pulse 1s infinite' : 'none' }}>
              <Zap size={16} />
              {running ? 'Chaos in progress…' : '💥 Inject Chaos'}
            </button>

            {!running && events.length > 0 && (
              <button onClick={() => setEvents([])}
                className="btn btn-ghost" style={{ width: '100%', justifyContent: 'center' }}>
                Clear log
              </button>
            )}
          </div>

          {/* What happens explainer */}
          <div className="rounded-xl p-4"
               style={{ background: '#0f172a', border: '1px solid var(--border)' }}>
            <p className="text-xs font-bold mb-2" style={{ color: 'var(--text-muted)' }}>
              What happens:
            </p>
            {[
              ['1', 'Seed N keys → WAL records written'],
              ['2', 'Flush buffer pool → pages on disk, WAL intact'],
              ['3', 'Evict all pages → simulate RAM loss (crash)'],
              ['4', 'WAL REDO recovery → pages restored from log'],
              ['5', 'Verify M random keys → assert zero data loss'],
            ].map(([n, txt]) => (
              <div key={n} className="flex gap-2 mb-2 text-xs">
                <span className="w-5 h-5 rounded-full flex items-center justify-center shrink-0 font-bold"
                      style={{ background: '#1e293b', color: '#38bdf8', fontSize: 10 }}>{n}</span>
                <span style={{ color: '#64748b' }}>{txt}</span>
              </div>
            ))}
          </div>

          {/* Recovery history sparkline */}
          {history.length > 1 && (
            <div className="rounded-xl p-4"
                 style={{ background: 'var(--bg-card)', border: '1px solid var(--border)' }}>
              <p className="text-xs font-bold mb-2" style={{ color: 'var(--text-muted)' }}>
                Recovery times (ms)
              </p>
              <svg width="100%" height="40" viewBox="0 0 200 40">
                {history.map((h, i) => {
                  const maxMs = Math.max(...history.map(x => x.recoveryMs), 1)
                  const x = (i / (history.length - 1)) * 190 + 5
                  const y = 36 - (h.recoveryMs / maxMs) * 30
                  return (
                    <g key={i}>
                      <line x1={x} y1={y} x2={x} y2="38"
                            stroke={h.passed ? '#34d399' : '#f87171'} strokeWidth="6" strokeLinecap="round" />
                    </g>
                  )
                })}
              </svg>
              <p className="text-xs mt-1" style={{ color: 'var(--text-muted)' }}>
                avg {Math.round(history.reduce((a, h) => a + h.recoveryMs, 0) / history.length)}ms
              </p>
            </div>
          )}
        </div>

        {/* ── Live event log ────────────────────────────────────────── */}
        <div style={{ flex: 1, display: "flex", flexDirection: "column" }}>
          {/* Crash animation overlay */}
          {isCrashPhase && (
            <div className="rounded-xl p-6 mb-4 text-center"
                 style={{ background: '#1a0000', border: '2px solid #f43f5e',
                          animation: 'pulse 0.5s infinite' }}>
              <p className="text-4xl mb-2">💥</p>
              <p className="text-lg font-bold" style={{ color: '#f43f5e' }}>CRASH SIMULATED</p>
              <p className="text-sm" style={{ color: '#f87171' }}>Buffer pool evicted — awaiting WAL recovery…</p>
            </div>
          )}

          {/* Result banner */}
          {lastComplete && (
            <div className="rounded-xl p-4 mb-4 flex items-center gap-4"
                 style={{
                   background: lastComplete.passed ? '#052e16' : '#450a0a',
                   border: `1px solid ${lastComplete.passed ? '#166534' : '#991b1b'}`
                 }}>
              {lastComplete.passed
                ? <CheckCircle size={32} style={{ color: '#34d399', flexShrink: 0 }} />
                : <XCircle    size={32} style={{ color: '#f87171', flexShrink: 0 }} />
              }
              <div>
                <p className="font-bold text-lg"
                   style={{ color: lastComplete.passed ? '#34d399' : '#f87171' }}>
                  {lastComplete.passed ? 'ZERO DATA LOSS ✓' : `DATA LOSS: ${lastComplete.lost} keys ✗`}
                </p>
                <p className="text-sm" style={{ color: '#94a3b8' }}>
                  Recovered in {lastComplete.recoveryMs}ms ·
                  {lastComplete.found}/{(lastComplete.found ?? 0) + (lastComplete.lost ?? 0)} keys verified ·
                  Run #{lastComplete.totalRuns}
                </p>
              </div>
            </div>
          )}

          {/* Event stream */}
          <div ref={logRef} className="terminal"
               style={{ flex: 1, overflowY: 'auto', minHeight: 300, borderRadius: 10 }}>
            {events.length === 0 ? (
              <div style={{ display: 'flex', flexDirection: 'column', alignItems: 'center', justifyContent: 'center', height: 200, gap: 12, color: 'var(--text-dim)' }}>
                <Shield size={36} color="var(--text-dim)" />
                <p style={{ margin: 0, fontSize: 13 }}>Press "Inject Chaos" to run a crash simulation</p>
                <p style={{ margin: 0, fontSize: 11 }}>WAL recovery will be animated step by step</p>
              </div>
            ) : (
              events.map((event, i) => (
                <div key={i} className="flex items-start gap-3 px-4 py-2.5"
                     style={{
                       borderBottom: '1px solid #0f172a',
                       background: event.phase === 'crash' || event.phase === 'crash_done'
                         ? '#1a0000' : 'transparent',
                       borderLeft: `3px solid ${PHASE_COLOR[event.phase] ?? '#334155'}`,
                     }}>
                  <span className="text-lg shrink-0">{PHASE_ICON[event.phase] ?? '•'}</span>
                  <div className="flex-1">
                    <p className="terminal-line-out" style={{ margin: 0, fontSize: 12 }}>
                      {event.message}
                    </p>
                    <p style={{ margin: 0, fontSize: 10, color: 'var(--text-dim)', fontFamily: 'JetBrains Mono, monospace' }}>
                      {new Date(event.timestampMs).toLocaleTimeString('en', { hour12: false })}
                    </p>
                  </div>
                  <span className="text-xs px-2 py-0.5 rounded font-mono shrink-0"
                        style={{ background: (PHASE_COLOR[event.phase] ?? '#334155') + '22',
                                 color: PHASE_COLOR[event.phase] ?? '#64748b' }}>
                    {event.phase}
                  </span>
                </div>
              ))
            )}
          </div>
        </div>
      </div>

      <style>{`
        @keyframes pulse {
          0%, 100% { opacity: 1; }
          50% { opacity: 0.6; }
        }
      `}</style>
    </div>
  )
}
