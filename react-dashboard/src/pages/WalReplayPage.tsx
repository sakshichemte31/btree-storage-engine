import { useState, useEffect, useRef, useCallback } from 'react'
import { Play, Pause, SkipBack, SkipForward, RefreshCw, ChevronRight } from 'lucide-react'

interface WalRecord {
  serial:      number
  type:        'BEGIN' | 'WRITE' | 'COMMIT' | 'ABORT'
  txnId:       number
  pageId:      number
  beforeBytes: number
  afterBytes:  number
  afterPreview:string
  offsetBytes: number
  totalSize:   number
  description: string
}

interface TxnSummary {
  txnId:       number
  status:      'COMMITTED' | 'ABORTED' | 'IN_FLIGHT'
  recordCount: number
  writeCount:  number
  pages:       number[]
}

interface SummaryData {
  totalTransactions: number
  committed:   number
  aborted:     number
  inFlight:    number
  transactions: TxnSummary[]
  recoveryCount: number
  lastRecoveryMs: number
  lastRecoveryDurationMs: number
}

const TYPE_COLOR: Record<string, string> = {
  BEGIN:  '#38bdf8',
  WRITE:  '#fb923c',
  COMMIT: '#34d399',
  ABORT:  '#f87171',
}
const TYPE_BG: Record<string, string> = {
  BEGIN:  '#0c2a3a',
  WRITE:  '#2a1500',
  COMMIT: '#052e16',
  ABORT:  '#2a0808',
}

const STATUS_COLOR: Record<string, string> = {
  COMMITTED: '#34d399',
  ABORTED:   '#f87171',
  IN_FLIGHT: '#fbbf24',
}

async function fetchRecords(limit = 500): Promise<{ records: WalRecord[]; walSizeBytes: number }> {
  const r = await fetch(`/api/wal/replay?limit=${limit}`)
  return r.json()
}

async function fetchSummary(): Promise<SummaryData> {
  const r = await fetch('/api/wal/replay/summary')
  return r.json()
}

export default function WalReplayPage() {
  const [records,  setRecords]  = useState<WalRecord[]>([])
  const [summary,  setSummary]  = useState<SummaryData | null>(null)
  const [walSize,  setWalSize]  = useState(0)
  const [loading,  setLoading]  = useState(false)
  const [playing,  setPlaying]  = useState(false)
  const [cursor,   setCursor]   = useState(-1)           // -1 = show all
  const [speed,    setSpeed]    = useState(400)          // ms per step
  const [selected, setSelected] = useState<WalRecord | null>(null)
  const [filter,   setFilter]   = useState<string>('ALL')
  const [selectedTxn, setSelectedTxn] = useState<number | null>(null)

  const intervalRef = useRef<ReturnType<typeof setInterval> | null>(null)
  const listRef     = useRef<HTMLDivElement>(null)

  const load = useCallback(async () => {
    setLoading(true)
    try {
      const [data, sum] = await Promise.all([fetchRecords(), fetchSummary()])
      setRecords(data.records)
      setWalSize(data.walSizeBytes)
      setSummary(sum)
      setCursor(-1)
    } catch { /* engine offline */ }
    finally { setLoading(false) }
  }, [])

  useEffect(() => { load() }, [load])

  // Auto-play step through
  useEffect(() => {
    if (!playing) { if (intervalRef.current) clearInterval(intervalRef.current); return }
    intervalRef.current = setInterval(() => {
      setCursor(c => {
        const next = c + 1
        if (next >= records.length) { setPlaying(false); return c }
        return next
      })
    }, speed)
    return () => { if (intervalRef.current) clearInterval(intervalRef.current) }
  }, [playing, records.length, speed])

  // Scroll to active record during playback
  useEffect(() => {
    if (cursor >= 0 && listRef.current) {
      const el = listRef.current.children[cursor] as HTMLElement
      el?.scrollIntoView({ block: 'nearest', behavior: 'smooth' })
    }
  }, [cursor])

  const filtered = records.filter(r => {
    if (filter !== 'ALL' && r.type !== filter) return false
    if (selectedTxn !== null && r.txnId !== selectedTxn) return false
    return true
  })

  const visible   = cursor === -1 ? filtered : filtered.slice(0, cursor + 1)
  const committed = summary?.committed ?? 0
  const total     = summary?.totalTransactions ?? 0
  const redoCount = records.filter(r => r.type === 'WRITE').length

  return (
    <div className="flex flex-col gap-4 h-full">
      {/* ── Header ────────────────────────────────────────────────── */}
      <div style={{ display: "flex", flexWrap: "wrap", alignItems: "flex-start", gap: 16, marginBottom: 4 }}>
        <h1 className="text-xl font-bold flex-1">WAL Replay Visualizer</h1>
        <span className="text-xs px-2 py-1 rounded font-mono"
              style={{ background: '#0f172a', color: '#64748b', border: '1px solid var(--border)' }}>
          {(walSize / 1024).toFixed(1)} KB on disk
        </span>
        <button onClick={load} disabled={loading}
          className="flex items-center gap-2 px-3 py-1.5 rounded-lg text-sm"
          style={{ background: 'var(--border)', color: 'var(--text-muted)' }}>
          <RefreshCw size={14} className={loading ? 'animate-spin' : ''} /> Reload
        </button>
      </div>

      {/* ── Summary KPIs ──────────────────────────────────────────── */}
      {summary && (
        <div className="grid grid-cols-2 md:grid-cols-5 gap-3">
          {[
            { label: 'Total Txns',  value: total,             color: '#94a3b8' },
            { label: 'Committed',   value: committed,         color: '#34d399' },
            { label: 'Aborted',     value: summary.aborted,   color: '#f87171' },
            { label: 'REDO Ops',    value: redoCount,         color: '#fb923c' },
            { label: 'Recoveries',  value: summary.recoveryCount, color: '#a78bfa' },
          ].map(k => (
            <div key={k.label} className="rounded-xl p-3"
                 style={{ background: 'var(--bg-card)', border: '1px solid var(--border)' }}>
              <p className="text-xs" style={{ color: 'var(--text-muted)' }}>{k.label}</p>
              <p className="text-2xl font-bold mt-1" style={{ color: k.color }}>{k.value}</p>
            </div>
          ))}
        </div>
      )}

      {summary && summary.lastRecoveryDurationMs > 0 && (
        <div className="px-4 py-2 rounded-lg text-sm"
             style={{ background: '#052e16', border: '1px solid #166534', color: '#86efac' }}>
          Last recovery: <strong>{summary.lastRecoveryDurationMs}ms</strong> · REDO replayed {redoCount} write records · {committed} transactions restored
        </div>
      )}

      <div className="flex gap-4 flex-1 min-h-0">
        {/* ── Left: Transaction list ──────────────────────────────── */}
        <div className="w-64 flex flex-col gap-2 overflow-y-auto shrink-0">
          <p className="text-xs font-semibold uppercase tracking-wider px-1"
             style={{ color: 'var(--text-muted)' }}>Transactions</p>
          <button onClick={() => setSelectedTxn(null)}
            className="text-left px-3 py-1.5 rounded-lg text-xs"
            style={{
              background: selectedTxn === null ? '#1e293b' : 'transparent',
              border: `1px solid ${selectedTxn === null ? 'var(--accent)' : 'transparent'}`,
              color: 'var(--text-primary)'
            }}>
            All transactions
          </button>
          {summary?.transactions.slice(0, 50).map(t => (
            <button key={t.txnId} onClick={() => setSelectedTxn(t.txnId === selectedTxn ? null : t.txnId)}
              className="text-left px-3 py-2 rounded-lg text-xs"
              style={{
                background: selectedTxn === t.txnId ? '#1e293b' : 'transparent',
                border: `1px solid ${selectedTxn === t.txnId ? STATUS_COLOR[t.status] : '#1e293b'}`,
              }}>
              <div className="flex items-center justify-between">
                <span style={{ color: '#94a3b8' }}>txn #{t.txnId}</span>
                <span className="font-semibold text-xs"
                      style={{ color: STATUS_COLOR[t.status] }}>
                  {t.status === 'COMMITTED' ? '✓' : t.status === 'ABORTED' ? '✗' : '…'}
                </span>
              </div>
              <div style={{ color: '#64748b' }} className="mt-0.5">
                {t.writeCount} writes · {t.pages.length} pages
              </div>
            </button>
          ))}
        </div>

        {/* ── Middle: WAL record stream ────────────────────────────── */}
        <div className="flex-1 flex flex-col min-w-0">
          {/* Playback controls */}
          <div className="flex items-center gap-2 mb-3 flex-wrap">
            <div className="flex items-center gap-1 rounded-lg overflow-hidden"
                 style={{ border: '1px solid var(--border)' }}>
              {['ALL','BEGIN','WRITE','COMMIT','ABORT'].map(f => (
                <button key={f} onClick={() => { setFilter(f); setCursor(-1) }}
                  className="px-2 py-1 text-xs font-medium transition-colors"
                  style={{
                    background: filter === f ? (TYPE_BG[f] ?? 'var(--bg-card)') : 'transparent',
                    color:      filter === f ? (TYPE_COLOR[f] ?? 'var(--text-primary)') : 'var(--text-muted)',
                    borderRight: '1px solid var(--border)'
                  }}>
                  {f}
                </button>
              ))}
            </div>

            <div className="flex items-center gap-1 ml-auto">
              <button onClick={() => setCursor(-1)}
                className="p-1.5 rounded" style={{ background: 'var(--border)' }}>
                <SkipBack size={14} style={{ color: 'var(--text-muted)' }} />
              </button>
              <button onClick={() => setCursor(c => Math.max(-1, c - 1))}
                className="p-1.5 rounded" style={{ background: 'var(--border)' }}>
                <ChevronRight size={14} style={{ color: 'var(--text-muted)', transform: 'rotate(180deg)' }} />
              </button>
              <button onClick={() => setPlaying(p => !p)} disabled={records.length === 0}
                className="flex items-center gap-2 px-3 py-1.5 rounded-lg text-sm font-medium"
                style={{ background: playing ? '#7c3aed' : '#0369a1', color: '#fff' }}>
                {playing ? <><Pause size={14} /> Pause</> : <><Play size={14} /> Play</>}
              </button>
              <button onClick={() => setCursor(c => Math.min(filtered.length - 1, c + 1))}
                className="p-1.5 rounded" style={{ background: 'var(--border)' }}>
                <ChevronRight size={14} style={{ color: 'var(--text-muted)' }} />
              </button>
              <button onClick={() => setCursor(filtered.length - 1)}
                className="p-1.5 rounded" style={{ background: 'var(--border)' }}>
                <SkipForward size={14} style={{ color: 'var(--text-muted)' }} />
              </button>
              <select value={speed} onChange={e => setSpeed(Number(e.target.value))}
                className="text-xs px-2 py-1 rounded ml-2"
                style={{ background: '#0f172a', border: '1px solid var(--border)', color: 'var(--text-muted)' }}>
                <option value={800}>0.5×</option>
                <option value={400}>1×</option>
                <option value={200}>2×</option>
                <option value={80}>5×</option>
                <option value={30}>10×</option>
              </select>
            </div>
          </div>

          {/* Progress bar */}
          {cursor >= 0 && (
            <div className="mb-2 rounded overflow-hidden" style={{ height: 4, background: 'var(--border)' }}>
              <div style={{
                height: '100%',
                width: `${((cursor + 1) / filtered.length) * 100}%`,
                background: 'linear-gradient(90deg, #38bdf8, #a78bfa)',
                transition: 'width 0.1s'
              }} />
            </div>
          )}

          {/* Record list */}
          <div ref={listRef}
               className="flex-1 overflow-y-auto rounded-xl"
               style={{ background: '#020817', border: '1px solid var(--border)' }}>
            {visible.length === 0 && (
              <div className="flex items-center justify-center h-48"
                   style={{ color: 'var(--text-muted)' }}>
                {loading ? 'Loading WAL…' : records.length === 0
                  ? 'WAL is empty — insert some keys first'
                  : 'No records match filter'}
              </div>
            )}
            {visible.map((rec, idx) => {
              const isActive  = cursor === idx
              const isSelected = selected?.serial === rec.serial
              return (
                <div key={rec.serial}
                     onClick={() => setSelected(isSelected ? null : rec)}
                     className="flex items-start gap-3 px-4 py-2 cursor-pointer transition-colors"
                     style={{
                       background: isActive
                         ? (TYPE_BG[rec.type] ?? '#1e293b')
                         : isSelected ? '#1e293b' : 'transparent',
                       borderBottom: '1px solid #0f172a',
                       borderLeft: `3px solid ${isActive ? TYPE_COLOR[rec.type] : 'transparent'}`,
                     }}>
                  {/* Type badge */}
                  <span className="text-xs font-bold font-mono shrink-0 w-14 pt-0.5 text-center rounded"
                        style={{ background: TYPE_BG[rec.type] ?? '#1e293b',
                                 color: TYPE_COLOR[rec.type] ?? '#fff' }}>
                    {rec.type}
                  </span>

                  {/* Content */}
                  <div className="flex-1 min-w-0">
                    <p className="text-sm" style={{ color: 'var(--text-primary)' }}>
                      {rec.description}
                    </p>
                    {rec.afterPreview && (
                      <p className="text-xs font-mono mt-0.5 truncate"
                         style={{ color: '#475569' }}>
                        {rec.afterPreview}
                      </p>
                    )}
                  </div>

                  {/* Meta */}
                  <div className="text-right shrink-0">
                    <p className="text-xs font-mono" style={{ color: '#475569' }}>
                      +{rec.totalSize}B
                    </p>
                    <p className="text-xs" style={{ color: '#334155' }}>
                      @{rec.offsetBytes}
                    </p>
                  </div>
                </div>
              )
            })}
          </div>

          {/* Counter */}
          <p className="text-xs mt-1" style={{ color: 'var(--text-muted)' }}>
            {cursor === -1 ? visible.length : cursor + 1} / {filtered.length} records shown
          </p>
        </div>

        {/* ── Right: Record detail ─────────────────────────────────── */}
        {selected && (
          <div className="w-72 rounded-xl p-4 overflow-y-auto shrink-0"
               style={{ background: 'var(--bg-card)', border: '1px solid var(--border)' }}>
            <div className="flex items-center justify-between mb-3">
              <p className="text-sm font-bold">Record Detail</p>
              <button onClick={() => setSelected(null)} style={{ color: 'var(--text-muted)' }}>✕</button>
            </div>

            <div className="rounded-lg px-3 py-2 text-center mb-3"
                 style={{ background: TYPE_BG[selected.type], border: `1px solid ${TYPE_COLOR[selected.type]}` }}>
              <span className="font-bold text-lg" style={{ color: TYPE_COLOR[selected.type] }}>
                {selected.type}
              </span>
            </div>

            {[
              ['Serial #',     selected.serial],
              ['Transaction',  '#' + selected.txnId],
              ['Page ID',      selected.pageId || '—'],
              ['Before image', selected.beforeBytes + ' bytes'],
              ['After image',  selected.afterBytes + ' bytes'],
              ['Record size',  selected.totalSize + ' bytes'],
              ['WAL offset',   selected.offsetBytes + ' bytes'],
            ].map(([label, val]) => (
              <div key={String(label)} className="flex justify-between py-1.5 text-xs"
                   style={{ borderBottom: '1px solid var(--border)' }}>
                <span style={{ color: 'var(--text-muted)' }}>{label}</span>
                <span className="font-mono" style={{ color: 'var(--text-primary)' }}>{val}</span>
              </div>
            ))}

            {selected.afterPreview && (
              <div className="mt-3">
                <p className="text-xs mb-1" style={{ color: 'var(--text-muted)' }}>
                  After-image preview (first 32 bytes)
                </p>
                <pre className="text-xs font-mono p-2 rounded overflow-x-auto"
                     style={{ background: '#020817', color: '#38bdf8' }}>
                  {selected.afterPreview}
                </pre>
              </div>
            )}

            <div className="mt-4 p-3 rounded-lg text-xs"
                 style={{ background: '#0f172a', color: '#64748b' }}>
              {selected.type === 'WRITE' &&
                '🔄 REDO: On recovery, this after-image is written to page ' + selected.pageId}
              {selected.type === 'COMMIT' &&
                '✅ All WRITE records for txn #' + selected.txnId + ' will be applied on recovery'}
              {selected.type === 'BEGIN' &&
                '🔵 Transaction opened. Writes buffered until COMMIT or ABORT.'}
              {selected.type === 'ABORT' &&
                '❌ Transaction aborted. All WRITE records for this txn are ignored on recovery.'}
            </div>
          </div>
        )}
      </div>
    </div>
  )
}
