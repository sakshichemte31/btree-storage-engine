import { useState, useRef, useEffect, useCallback } from 'react'
import { Terminal as TermIcon } from 'lucide-react'

interface HistoryEntry {
  id:        number
  sql:       string
  result:    string
  latencyMs: number
  success:   boolean
  ts:        Date
}

const AUTOCOMPLETE: string[] = [
  'SELECT * FROM',
  'SELECT * FROM users WHERE id =',
  'SELECT * FROM users WHERE id BETWEEN 1 AND 100',
  'INSERT INTO users VALUES',
  'DELETE FROM users WHERE id =',
  'CREATE TABLE users (id INTEGER, name VARCHAR, score INTEGER)',
  'EXPLAIN SELECT * FROM users WHERE id =',
  'EXPLAIN SELECT * FROM users WHERE id BETWEEN 1 AND 100',
]

const SHORTCUTS = [
  { label: 'CREATE table',      sql: 'CREATE TABLE demo (id INTEGER, val VARCHAR)' },
  { label: 'INSERT 1',          sql: 'INSERT INTO demo VALUES (1, hello)' },
  { label: 'SELECT by key',     sql: 'SELECT * FROM demo WHERE id = 1' },
  { label: 'Range 1-100',       sql: 'SELECT * FROM demo WHERE id BETWEEN 1 AND 100' },
  { label: 'DELETE key',        sql: 'DELETE FROM demo WHERE id = 1' },
  { label: 'EXPLAIN point',     sql: 'EXPLAIN SELECT * FROM demo WHERE id = 1' },
  { label: 'EXPLAIN range',     sql: 'EXPLAIN SELECT * FROM demo WHERE id BETWEEN 1 AND 1000' },
]

let idSeq = 0

function formatResult(data: Record<string, unknown>): string {
  if (!data.success) return `ERROR: ${data.message}`

  const rows = data.rows as Array<Record<string, unknown>> | undefined
  const plan = data.plan as Record<string, unknown> | undefined
  const msg  = data.message as string | undefined

  if (plan) {
    const lines = Object.entries(plan).map(([k, v]) => `  ${k}: ${v}`)
    return `EXPLAIN\n${lines.join('\n')}`
  }
  if (rows && rows.length > 0) {
    const cols = Object.keys(rows[0])
    const widths = cols.map(c => Math.max(c.length,
      ...rows.map(r => String(r[c] ?? '').length)))
    const header = cols.map((c, i) => c.padEnd(widths[i])).join('  │  ')
    const sep    = widths.map(w => '─'.repeat(w)).join('──┼──')
    const body   = rows.map(r =>
      cols.map((c, i) => String(r[c] ?? '').padEnd(widths[i])).join('  │  ')
    )
    return `${header}\n${sep}\n${body.join('\n')}\n(${rows.length} row${rows.length !== 1 ? 's' : ''})`
  }
  return msg ?? 'OK'
}

function colorize(text: string, success: boolean): React.ReactNode[] {
  if (!success) return [<span key="0" style={{ color: '#f87171' }}>{text}</span>]

  const lines = text.split('\n')
  return lines.map((line, i) => {
    let color = '#e2e8f0'
    if (line.startsWith('EXPLAIN'))        color = '#a78bfa'
    else if (line.startsWith('ERROR'))     color = '#f87171'
    else if (line.includes('│'))           color = '#94a3b8'
    else if (line.startsWith('──') || line.startsWith('  ──')) color = '#334155'
    else if (line.startsWith('('))         color = '#64748b'
    else if (line.startsWith('  '))        color = '#38bdf8'
    return <span key={i} style={{ color }}>{line}{i < lines.length - 1 ? '\n' : ''}</span>
  })
}

export default function ReplPage() {
  const [input,    setInput]    = useState('')
  const [history,  setHistory]  = useState<HistoryEntry[]>([])
  const [cmdHist,  setCmdHist]  = useState<string[]>([])
  const [histIdx,  setHistIdx]  = useState(-1)
  const [suggest,  setSuggest]  = useState<string[]>([])
  const [sugIdx,   setSugIdx]   = useState(-1)
  const [running,  setRunning]  = useState(false)
  const outputRef = useRef<HTMLDivElement>(null)
  const inputRef  = useRef<HTMLInputElement>(null)

  // Scroll to bottom on new output
  useEffect(() => {
    if (outputRef.current) {
      outputRef.current.scrollTop = outputRef.current.scrollHeight
    }
  }, [history])

  // Autocomplete
  useEffect(() => {
    if (input.length < 2) { setSuggest([]); return }
    const up = input.toUpperCase()
    const matches = AUTOCOMPLETE.filter(s => s.toUpperCase().startsWith(up))
    setSuggest(matches.slice(0, 5))
    setSugIdx(-1)
  }, [input])

  const execute = useCallback(async (sql: string) => {
    if (!sql.trim() || running) return
    setRunning(true)
    const t0 = performance.now()

    try {
      const isExplain = sql.trim().toUpperCase().startsWith('EXPLAIN')
      const url       = isExplain
        ? `/api/explain?sql=${encodeURIComponent(sql)}`
        : '/api/query'
      const options   = isExplain ? undefined : {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({ sql }),
      }
      const res  = await fetch(url, options)
      const data: Record<string, unknown> = await res.json()
      const ms   = performance.now() - t0
      const text = formatResult(data)

      setHistory(h => [...h, {
        id:        ++idSeq,
        sql,
        result:    text,
        latencyMs: ms,
        success:   (data.success as boolean) ?? true,
        ts:        new Date(),
      }])

      setCmdHist(h => [sql, ...h.filter(x => x !== sql).slice(0, 99)])
      setHistIdx(-1)
    } catch (e) {
      setHistory(h => [...h, {
        id:        ++idSeq,
        sql,
        result:    `Network error: ${e}`,
        latencyMs: performance.now() - t0,
        success:   false,
        ts:        new Date(),
      }])
    } finally {
      setRunning(false)
      setInput('')
      setSuggest([])
      inputRef.current?.focus()
    }
  }, [running])

  const handleKey = (e: React.KeyboardEvent<HTMLInputElement>) => {
    if (e.key === 'Enter' && !e.shiftKey) {
      e.preventDefault()
      if (sugIdx >= 0 && suggest[sugIdx]) {
        setInput(suggest[sugIdx])
        setSuggest([])
        setSugIdx(-1)
      } else {
        execute(input)
      }
    } else if (e.key === 'ArrowUp') {
      e.preventDefault()
      if (suggest.length > 0) {
        setSugIdx(i => Math.max(0, i - 1))
      } else {
        const next = Math.min(histIdx + 1, cmdHist.length - 1)
        setHistIdx(next)
        if (cmdHist[next]) setInput(cmdHist[next])
      }
    } else if (e.key === 'ArrowDown') {
      e.preventDefault()
      if (suggest.length > 0) {
        setSugIdx(i => Math.min(suggest.length - 1, i + 1))
      } else {
        const next = Math.max(-1, histIdx - 1)
        setHistIdx(next)
        setInput(next === -1 ? '' : cmdHist[next])
      }
    } else if (e.key === 'Tab') {
      e.preventDefault()
      if (suggest.length > 0) {
        setInput(suggest[sugIdx >= 0 ? sugIdx : 0])
        setSuggest([])
      }
    } else if (e.key === 'Escape') {
      setSuggest([])
      setSugIdx(-1)
    } else if (e.key === 'l' && e.ctrlKey) {
      e.preventDefault()
      setHistory([])
    }
  }

  const latencyColor = (ms: number) =>
    ms < 2 ? '#34d399' : ms < 10 ? '#fbbf24' : '#f87171'

  return (
    <div className="flex gap-4 h-full">
      {/* ── Terminal ──────────────────────────────────────────────── */}
      <div className="flex-1 flex flex-col rounded-xl overflow-hidden"
           style={{ background: '#020817', border: '1px solid var(--border)', fontFamily: 'monospace' }}>
        {/* Title bar */}
        <div className="flex items-center gap-3 px-4 py-2.5"
             style={{ background: '#0f172a', borderBottom: '1px solid var(--border)' }}>
          <div className="flex gap-1.5">
            <span className="w-3 h-3 rounded-full" style={{ background: '#f43f5e' }} />
            <span className="w-3 h-3 rounded-full" style={{ background: '#f59e0b' }} />
            <span className="w-3 h-3 rounded-full" style={{ background: '#22c55e' }} />
          </div>
          <TermIcon size={14} style={{ color: '#38bdf8' }} />
          <span className="text-xs font-medium" style={{ color: '#64748b' }}>
            btree-engine — SQL REPL
          </span>
          <span className="ml-auto text-xs" style={{ color: '#334155' }}>
            Ctrl+L clear · ↑↓ history · Tab complete
          </span>
          {history.length > 0 && (
            <button onClick={() => setHistory([])}
              className="text-xs px-2 py-0.5 rounded"
              style={{ background: '#1e293b', color: '#64748b' }}>
              Clear
            </button>
          )}
        </div>

        {/* Output area */}
        <div ref={outputRef} className="flex-1 overflow-y-auto p-4 text-sm">
          {/* Welcome banner */}
          {history.length === 0 && (
            <div style={{ color: '#334155' }}>
              <pre style={{ color: '#1e293b', fontSize: 10 }}>{`
  ██████╗ ████████╗██████╗ ███████╗███████╗
  ██╔══██╗╚══██╔══╝██╔══██╗██╔════╝██╔════╝
  ██████╔╝   ██║   ██████╔╝█████╗  █████╗
  ██╔══██╗   ██║   ██╔══██╗██╔══╝  ██╔══╝
  ██████╔╝   ██║   ██║  ██║███████╗███████╗
  ╚═════╝    ╚═╝   ╚═╝  ╚═╝╚══════╝╚══════╝`}</pre>
              <p style={{ color: '#38bdf8', marginTop: 8 }}>B+ Tree Storage Engine — Interactive REPL</p>
              <p style={{ color: '#334155', marginTop: 4 }}>Type SQL and press Enter. Use ↑↓ for history.</p>
              <p style={{ color: '#334155' }}>
                Start with:{' '}
                <span style={{ color: '#38bdf8' }}>
                  CREATE TABLE users (id INTEGER, name VARCHAR)
                </span>
              </p>
            </div>
          )}

          {/* History entries */}
          {history.map(entry => (
            <div key={entry.id} className="mb-4">
              {/* Prompt + command */}
              <div className="flex items-center gap-2">
                <span style={{ color: '#34d399' }}>▶</span>
                <span style={{ color: '#e2e8f0' }}>{entry.sql}</span>
                <span className="ml-auto text-xs"
                      style={{ color: latencyColor(entry.latencyMs) }}>
                  {entry.latencyMs.toFixed(1)}ms
                </span>
              </div>
              {/* Result */}
              <pre className="mt-1 text-sm leading-relaxed whitespace-pre-wrap"
                   style={{ paddingLeft: 20 }}>
                {colorize(entry.result, entry.success)}
              </pre>
            </div>
          ))}

          {running && (
            <div className="flex items-center gap-2" style={{ color: '#64748b' }}>
              <span style={{ color: '#34d399' }}>▶</span>
              <span className="animate-pulse">executing…</span>
            </div>
          )}
        </div>

        {/* Input area */}
        <div className="relative" style={{ borderTop: '1px solid var(--border)' }}>
          {/* Suggestions dropdown */}
          {suggest.length > 0 && (
            <div className="absolute bottom-full left-0 right-0 z-10 overflow-hidden"
                 style={{ background: '#0f172a', border: '1px solid var(--border)',
                          borderBottom: 'none', borderRadius: '8px 8px 0 0' }}>
              {suggest.map((s, i) => (
                <div key={i}
                     onClick={() => { setInput(s); setSuggest([]); inputRef.current?.focus() }}
                     className="px-4 py-2 text-xs cursor-pointer"
                     style={{
                       background: i === sugIdx ? '#1e293b' : 'transparent',
                       color: i === sugIdx ? '#38bdf8' : '#64748b',
                       borderBottom: '1px solid #0f172a'
                     }}>
                  {s}
                </div>
              ))}
            </div>
          )}

          {/* Input row */}
          <div style={{ display: "flex", alignItems: "center", gap: 10, padding: "10px 14px", borderTop: "1px solid var(--divider)", flexShrink: 0 }}>
            <span className="terminal-prompt" style={{ fontSize: 14, userSelect: "none" }}>▶</span>
            <input
              ref={inputRef}
              value={input}
              onChange={e => setInput(e.target.value)}
              onKeyDown={handleKey}
              placeholder="Enter SQL..."
              disabled={running}
              autoFocus
              style={{ flex: 1, background: "transparent", outline: "none", fontSize: 13, color: "var(--text-primary)", caretColor: "var(--success)", fontFamily: "JetBrains Mono, monospace", border: "none" }}
            />
            {input && (
              <button onClick={() => execute(input)} disabled={running}
                className="btn btn-primary" style={{ padding: "4px 12px" }}>
                Run
              </button>
            )}
          </div>
        </div>
      </div>

      {/* ── Sidebar ───────────────────────────────────────────────── */}
      <div style={{ width: 220, display: "flex", flexDirection: "column", gap: 12, flexShrink: 0 }}>
        {/* Shortcuts */}
        <div style={{ background: "var(--bg-card)", border: "1px solid var(--border)", borderRadius: 12, padding: 14 }}>
          <p className="section-label" style={{ marginBottom: 10 }}>Quick Queries</p>
          <div style={{ display: "flex", flexDirection: "column", gap: 2 }}>
            {SHORTCUTS.map(s => (
              <button key={s.label}
                      onClick={() => { setInput(s.sql); inputRef.current?.focus() }}
                style={{ textAlign: "left", padding: "6px 8px", borderRadius: 6, border: "none", cursor: "pointer", background: "transparent", fontSize: 11, color: "var(--accent)", fontFamily: "JetBrains Mono, monospace", transition: "background 0.15s" }}
                onMouseEnter={e => (e.currentTarget.style.background = "var(--bg-card-hover)")}
                onMouseLeave={e => (e.currentTarget.style.background = "transparent")}>
                {s.label}
              </button>
            ))}
          </div>
        </div>

        {/* History */}
        {cmdHist.length > 0 && (
          <div style={{ background: "var(--bg-card)", border: "1px solid var(--border)", borderRadius: 12, padding: 14 }}>
            <div style={{ display: "flex", alignItems: "center", justifyContent: "space-between", marginBottom: 10 }}>
              <p className="section-label">History</p>
              <button onClick={() => { setCmdHist([]); setHistIdx(-1) }} style={{ fontSize: 10, color: "var(--text-dim)", background: "none", border: "none", cursor: "pointer" }}>clear</button>
            </div>
            <div style={{ display: "flex", flexDirection: "column", gap: 2, maxHeight: 180, overflowY: "auto" }}>
              {cmdHist.slice(0, 20).map((sql, i) => (
                <button key={i} onClick={() => { setInput(sql); inputRef.current?.focus() }}
                  style={{ textAlign: "left", padding: "5px 8px", borderRadius: 6, border: "none", cursor: "pointer", background: "transparent", fontSize: 11, color: "var(--text-dim)", fontFamily: "JetBrains Mono, monospace", overflow: "hidden", textOverflow: "ellipsis", whiteSpace: "nowrap", transition: "color 0.15s" }}
                  onMouseEnter={e => (e.currentTarget.style.color = "var(--text-primary)")}
                  onMouseLeave={e => (e.currentTarget.style.color = "var(--text-dim)")}>
                  {sql}
                </button>
              ))}
            </div>
          </div>
        )}

        {/* Session stats */}
        {history.length > 0 && (
          <div style={{ background: "var(--bg-card)", border: "1px solid var(--border)", borderRadius: 12, padding: 14 }}>
            <p className="section-label" style={{ marginBottom: 10 }}>Session Stats</p>
            {[
              ['Queries', history.length],
              ['Success', history.filter(h => h.success).length],
              ['Errors', history.filter(h => !h.success).length],
              ['Avg', (history.reduce((a, h) => a + h.latencyMs, 0) / history.length).toFixed(1) + 'ms'],
              ['Min', Math.min(...history.map(h => h.latencyMs)).toFixed(1) + 'ms'],
              ['Max', Math.max(...history.map(h => h.latencyMs)).toFixed(1) + 'ms'],
            ].map(([label, val]) => (
              <div key={String(label)} style={{ display: "flex", justifyContent: "space-between", padding: "6px 0", borderBottom: "1px solid var(--divider)", fontSize: 11 }}>
                <span style={{ color: "var(--text-muted)" }}>{label}</span>
                <span style={{ color: "var(--text-primary)", fontFamily: "JetBrains Mono, monospace" }}>{val}</span>
              </div>
            ))}
          </div>
        )}
      </div>
    </div>
  )
}
