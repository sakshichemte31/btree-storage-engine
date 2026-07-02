import { useState, useEffect, useCallback, useRef } from 'react'
import { RefreshCw, Layers } from 'lucide-react'

interface PageSlot {
  pageId:   number
  type:     string
  dirty:    boolean
  pinned:   boolean
  pinCount: number
  ageMs:    number
  heat:     number
  state:    'HOT' | 'WARM' | 'COLD' | 'DIRTY' | 'PINNED' | 'EMPTY'
}

interface HeatmapData {
  capacity:        number
  used:            number
  utilizationPct:  number
  hitRate:         number
  hitCount:        number
  missCount:       number
  evictions:       number
  diskPages:       number
  timestampMs:     number
  slots:           PageSlot[]
}

// History for sparkline
interface Snapshot {
  ts:           number
  hitRate:      number
  used:         number
  evictions:    number
}

const STATE_COLOR: Record<string, string> = {
  PINNED: '#f43f5e',
  DIRTY:  '#fb923c',
  HOT:    '#22d3ee',
  WARM:   '#38bdf8',
  COLD:   '#1e40af',
  EMPTY:  '#0f172a',
}

const STATE_LABEL: Record<string, string> = {
  PINNED: 'Pinned (in-use)',
  DIRTY:  'Dirty (unflushed)',
  HOT:    'Hot (< 1s ago)',
  WARM:   'Warm (< 5s ago)',
  COLD:   'Cold (> 5s)',
  EMPTY:  'Empty slot',
}

function heatToOpacity(heat: number, state: string): number {
  if (state === 'EMPTY') return 0.08
  return 0.2 + heat * 0.8
}

export default function HeatmapPage() {
  const [data,     setData]     = useState<HeatmapData | null>(null)
  const [history,  setHistory]  = useState<Snapshot[]>([])
  const [selected, setSelected] = useState<PageSlot | null>(null)
  const [refresh,  setRefresh]  = useState(1000)    // ms
  const [paused,   setPaused]   = useState(false)
  const [tooltip,  setTooltip]  = useState<{ slot: PageSlot; x: number; y: number } | null>(null)
  const canvasRef = useRef<HTMLDivElement>(null)

  const load = useCallback(async () => {
    try {
      const res = await fetch('/api/buffer/heatmap')
      const d: HeatmapData = await res.json()
      setData(d)
      setHistory(h => {
        const next = [...h, {
          ts:        d.timestampMs,
          hitRate:   d.hitRate,
          used:      d.used,
          evictions: d.evictions,
        }]
        return next.slice(-120)  // keep 2 minutes @ 1s
      })
    } catch { /* engine offline */ }
  }, [])

  useEffect(() => { load() }, [load])
  useEffect(() => {
    if (paused) return
    const id = setInterval(load, refresh)
    return () => clearInterval(id)
  }, [load, refresh, paused])

  if (!data) return (
    <div className="flex items-center justify-center h-64" style={{ color: 'var(--text-muted)' }}>
      Waiting for engine…
    </div>
  )

  // Determine grid dimensions
  const cols   = Math.ceil(Math.sqrt(data.capacity * 1.6))
  const rows   = Math.ceil(data.capacity / cols)
  const hitPct = (data.hitRate * 100).toFixed(1)

  // Mini sparkline path for hit rate
  const sparkPath = history.length > 1 ? (() => {
    const W = 120, H = 32
    const vals = history.map(h => h.hitRate)
    const mn = Math.min(...vals), mx = Math.max(...vals, mn + 0.01)
    const pts = vals.map((v, i) => {
      const x = (i / (vals.length - 1)) * W
      const y = H - ((v - mn) / (mx - mn)) * H
      return `${x},${y}`
    })
    return 'M' + pts.join('L')
  })() : ''

  return (
    <div className="flex flex-col gap-4 h-full">
      {/* ── Header ──────────────────────────────────────────────────── */}
      <div style={{ display: "flex", flexWrap: "wrap", alignItems: "flex-start", gap: 16 }}>
        <h1 className="text-xl font-bold flex-1 flex items-center gap-2">
          <Layers size={20} style={{ color: 'var(--accent)' }} />
          Buffer Pool Heatmap
        </h1>
        <label className="text-xs flex items-center gap-2" style={{ color: 'var(--text-muted)' }}>
          Refresh
          <select value={refresh} onChange={e => setRefresh(Number(e.target.value))}
            className="px-2 py-1 rounded text-xs"
            style={{ background: '#0f172a', border: '1px solid var(--border)', color: 'var(--text-primary)' }}>
            <option value={500}>0.5s</option>
            <option value={1000}>1s</option>
            <option value={2000}>2s</option>
            <option value={5000}>5s</option>
          </select>
        </label>
        <button onClick={() => setPaused(p => !p)}
          className="px-3 py-1.5 rounded-lg text-xs font-medium"
          style={{ background: paused ? '#7c3aed' : 'var(--border)', color: '#fff' }}>
          {paused ? '▶ Resume' : '⏸ Pause'}
        </button>
        <button onClick={load} className="p-1.5 rounded" style={{ background: 'var(--border)' }}>
          <RefreshCw size={14} style={{ color: 'var(--text-muted)' }} />
        </button>
      </div>

      {/* ── KPI strip ───────────────────────────────────────────────── */}
      <div className="grid grid-cols-2 md:grid-cols-5 gap-3">
        {[
          { label: 'Capacity',    value: data.capacity,              unit: 'pages',   color: '#94a3b8' },
          { label: 'In Use',      value: data.used,                  unit: 'pages',   color: '#38bdf8' },
          { label: 'Utilization', value: data.utilizationPct.toFixed(1), unit: '%',  color: '#a78bfa' },
          { label: 'Hit Rate',    value: hitPct,                     unit: '%',       color: '#34d399' },
          { label: 'Disk Pages',  value: data.diskPages.toLocaleString(), unit: '',  color: '#fb923c' },
        ].map(k => (
          <div key={k.label} className="rounded-xl p-3"
               style={{ background: 'var(--bg-card)', border: '1px solid var(--border)' }}>
            <p className="text-xs" style={{ color: 'var(--text-muted)' }}>{k.label}</p>
            <p className="text-xl font-bold" style={{ color: k.color }}>
              {k.value}<span className="text-xs ml-0.5 font-normal" style={{ color: 'var(--text-muted)' }}>{k.unit}</span>
            </p>
          </div>
        ))}
      </div>

      <div className="flex gap-4 flex-1 min-h-0">
        {/* ── Heatmap grid ─────────────────────────────────────────── */}
        <div className="flex-1 flex flex-col min-w-0">
          {/* Sparkline */}
          {history.length > 2 && (
            <div className="mb-3 rounded-lg px-4 py-3"
                 style={{ background: 'var(--bg-card)', border: '1px solid var(--border)' }}>
              <p className="text-xs mb-1" style={{ color: 'var(--text-muted)' }}>Hit rate over time</p>
              <svg width="100%" height="32" viewBox="0 0 120 32" preserveAspectRatio="none">
                <path d={sparkPath} fill="none" stroke="#38bdf8" strokeWidth="1.5" />
                <line x1="0" y1="0" x2="0" y2="32" stroke="#334155" strokeWidth="0.5" />
                <line x1="0" y1="32" x2="120" y2="32" stroke="#334155" strokeWidth="0.5" />
              </svg>
            </div>
          )}

          {/* Grid */}
          <div ref={canvasRef}
               className="flex-1 rounded-xl p-4 overflow-auto"
               style={{ background: '#020817', border: '1px solid var(--border)' }}>
            <div style={{
              display: 'grid',
              gridTemplateColumns: `repeat(${cols}, 1fr)`,
              gap: 3,
            }}>
              {data.slots.map((slot, i) => {
                const color   = STATE_COLOR[slot.state]
                const opacity = heatToOpacity(slot.heat, slot.state)
                const isSelected = selected?.pageId === slot.pageId && slot.state !== 'EMPTY'
                return (
                  <div key={i}
                       title={slot.state === 'EMPTY'
                         ? 'Empty slot'
                         : `Page ${slot.pageId} · ${slot.type} · ${slot.state}${slot.dirty ? ' · DIRTY' : ''}`}
                       onClick={() => slot.state !== 'EMPTY' && setSelected(
                         selected?.pageId === slot.pageId ? null : slot)}
                       onMouseEnter={e => {
                         const rect = (e.target as HTMLElement).getBoundingClientRect()
                         setTooltip({ slot, x: rect.left, y: rect.top })
                       }}
                       onMouseLeave={() => setTooltip(null)}
                       style={{
                         aspectRatio: '1',
                         borderRadius: 2,
                         backgroundColor: color,
                         opacity,
                         cursor: slot.state === 'EMPTY' ? 'default' : 'pointer',
                         outline: isSelected ? `2px solid ${color}` : 'none',
                         outlineOffset: 1,
                         transition: 'opacity 0.3s',
                       }} />
                )
              })}
            </div>
          </div>

          {/* Legend */}
          <div className="flex flex-wrap gap-4 mt-3 text-xs" style={{ color: 'var(--text-muted)' }}>
            {Object.entries(STATE_COLOR).map(([state, color]) => (
              <span key={state} className="flex items-center gap-1.5">
                <span className="w-3 h-3 rounded-sm shrink-0"
                      style={{ background: color, opacity: state === 'EMPTY' ? 0.3 : 0.9 }} />
                {STATE_LABEL[state]}
              </span>
            ))}
          </div>
        </div>

        {/* ── Page inspector ────────────────────────────────────────── */}
        {selected && selected.state !== 'EMPTY' && (
          <div className="w-64 rounded-xl p-4 flex flex-col gap-3 overflow-y-auto shrink-0"
               style={{ background: 'var(--bg-card)', border: '1px solid var(--border)' }}>
            <div className="flex items-center justify-between">
              <p className="text-sm font-bold">Page Inspector</p>
              <button onClick={() => setSelected(null)} style={{ color: 'var(--text-muted)' }}>✕</button>
            </div>

            <div className="rounded-lg p-2 text-center"
                 style={{ background: STATE_COLOR[selected.state] + '22',
                          border: `1px solid ${STATE_COLOR[selected.state]}` }}>
              <p className="text-xs" style={{ color: STATE_COLOR[selected.state] }}>
                {selected.state}
              </p>
            </div>

            {[
              ['Page ID',   selected.pageId],
              ['Type',      selected.type],
              ['Dirty',     selected.dirty ? '⚠ Yes — unflushed' : '✓ Clean'],
              ['Pinned',    selected.pinned ? `Yes (${selected.pinCount} pins)` : 'No'],
              ['Age',       selected.ageMs >= 0 ? selected.ageMs + ' ms' : '—'],
              ['Heat score', (selected.heat * 100).toFixed(0) + '%'],
            ].map(([label, val]) => (
              <div key={String(label)} className="flex justify-between py-1.5 text-xs"
                   style={{ borderBottom: '1px solid var(--border)' }}>
                <span style={{ color: 'var(--text-muted)' }}>{label}</span>
                <span className="font-mono" style={{
                  color: label === 'Dirty' && selected.dirty ? '#fb923c' : 'var(--text-primary)'
                }}>
                  {val}
                </span>
              </div>
            ))}

            {/* Heat bar */}
            <div>
              <p className="text-xs mb-1" style={{ color: 'var(--text-muted)' }}>Heat</p>
              <div className="rounded overflow-hidden" style={{ background: 'var(--border)', height: 8 }}>
                <div style={{
                  width: `${selected.heat * 100}%`,
                  height: '100%',
                  background: `linear-gradient(90deg, #1e40af, ${STATE_COLOR[selected.state]})`,
                  transition: 'width 0.3s'
                }} />
              </div>
            </div>
          </div>
        )}

        {/* Stats sidebar */}
        <div className="w-56 flex flex-col gap-3 shrink-0">
          <p className="text-xs font-semibold uppercase tracking-wider"
             style={{ color: 'var(--text-muted)' }}>Pool Stats</p>

          {[
            { label: 'Cache Hits',    value: data.hitCount.toLocaleString(),    color: '#34d399' },
            { label: 'Cache Misses',  value: data.missCount.toLocaleString(),   color: '#f87171' },
            { label: 'Evictions',     value: data.evictions.toLocaleString(),   color: '#fb923c' },
          ].map(s => (
            <div key={s.label} className="rounded-xl p-3"
                 style={{ background: 'var(--bg-card)', border: '1px solid var(--border)' }}>
              <p className="text-xs" style={{ color: 'var(--text-muted)' }}>{s.label}</p>
              <p className="text-lg font-bold" style={{ color: s.color }}>{s.value}</p>
            </div>
          ))}

          {/* State breakdown */}
          <div className="rounded-xl p-3"
               style={{ background: 'var(--bg-card)', border: '1px solid var(--border)' }}>
            <p className="text-xs mb-2" style={{ color: 'var(--text-muted)' }}>State breakdown</p>
            {Object.entries(STATE_COLOR)
              .filter(([s]) => s !== 'EMPTY')
              .map(([state, color]) => {
                const count = data.slots.filter(s => s.state === state).length
                const pct   = data.capacity > 0 ? (count / data.capacity) * 100 : 0
                return (
                  <div key={state} className="mb-1.5">
                    <div className="flex justify-between text-xs mb-0.5">
                      <span style={{ color }}>{state}</span>
                      <span style={{ color: 'var(--text-muted)' }}>{count}</span>
                    </div>
                    <div className="rounded overflow-hidden" style={{ background: '#0f172a', height: 4 }}>
                      <div style={{ width: `${pct}%`, height: '100%', background: color, transition: 'width 0.3s' }} />
                    </div>
                  </div>
                )
              })}
          </div>
        </div>
      </div>
    </div>
  )
}
