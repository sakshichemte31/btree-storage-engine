import { useState } from 'react'
import { executeQuery, explainQuery } from '../lib/api'
import { useEngineConfig } from '../hooks/useEngineConfig'
import { Terminal, Zap, ChevronRight, Clock, Hash } from 'lucide-react'

const EXAMPLE_QUERIES = [
  { label: 'CREATE', sql: 'CREATE TABLE users (id INTEGER, name VARCHAR, age INTEGER)' },
  { label: 'INSERT', sql: 'INSERT INTO users VALUES (1, Alice, 30)' },
  { label: 'INSERT', sql: 'INSERT INTO users VALUES (2, Bob, 25)' },
  { label: 'SELECT', sql: 'SELECT * FROM users WHERE id = 1' },
  { label: 'RANGE',  sql: 'SELECT * FROM users WHERE id BETWEEN 1 AND 100' },
  { label: 'DELETE', sql: 'DELETE FROM users WHERE id = 2' },
  { label: 'EXPLAIN',sql: 'EXPLAIN SELECT * FROM users WHERE id = 42' },
  { label: 'EXPLAIN',sql: 'EXPLAIN SELECT * FROM users WHERE id BETWEEN 1 AND 1000' },
]

const LABEL_COLORS: Record<string, string> = {
  CREATE: 'var(--purple)', INSERT: 'var(--success)', SELECT: 'var(--accent)',
  RANGE: '#7dd3fc', DELETE: 'var(--danger)', EXPLAIN: 'var(--warning)',
}

interface QueryResult {
  success: boolean
  message: string
  rows:    Record<string, unknown>[]
  plan?:   Record<string, unknown>
}

function PlanTree({ plan }: { plan: Record<string, unknown> }) {
  return (
    <div style={{ background: 'var(--bg-secondary)', border: '1px solid var(--border)', borderRadius: 8, padding: '14px 16px' }}>
      <p className="section-label" style={{ color: 'var(--purple)', marginBottom: 12 }}>Execution Plan</p>
      {Object.entries(plan).map(([key, val]) => (
        <div key={key} style={{ display: 'flex', alignItems: 'flex-start', gap: 8, padding: '6px 0', borderBottom: '1px solid var(--divider)' }}>
          <ChevronRight size={13} color="var(--accent)" style={{ marginTop: 1, flexShrink: 0 }} />
          <span style={{ color: 'var(--text-muted)', fontSize: 12, minWidth: 200, fontFamily: 'JetBrains Mono, monospace' }}>{key}</span>
          <span style={{ color: 'var(--text-primary)', fontSize: 12, fontFamily: 'JetBrains Mono, monospace' }}>{String(val)}</span>
        </div>
      ))}
    </div>
  )
}

export default function QueryPage() {
  const [sql,       setSql]       = useState('')
  const [result,    setResult]    = useState<QueryResult | null>(null)
  const [loading,   setLoading]   = useState(false)
  const [history,   setHistory]   = useState<string[]>([])
  const [latencyMs, setLatencyMs] = useState<number | null>(null)
  const { config } = useEngineConfig()

  const run = async () => {
    if (!sql.trim()) return
    setLoading(true)
    const t0 = performance.now()
    try {
      const isExplain = sql.trim().toUpperCase().startsWith('EXPLAIN')
      const data = isExplain ? await explainQuery(sql) : await executeQuery(sql)
      setResult(data)
      setLatencyMs(performance.now() - t0)
      setHistory(h => [sql, ...h.filter(q => q !== sql).slice(0, 19)])
    } catch (e: unknown) {
      setResult({ success: false, message: String(e), rows: [] })
      setLatencyMs(performance.now() - t0)
    } finally { setLoading(false) }
  }

  const handleKey = (e: React.KeyboardEvent) => {
    if (e.key === 'Enter' && (e.metaKey || e.ctrlKey)) run()
  }

  const targetMs = config?.searchTargetMs ?? 2.0
  const latencyColor = latencyMs == null ? 'var(--text-muted)'
    : latencyMs < targetMs ? 'var(--success)' : latencyMs < targetMs * 3 ? 'var(--warning)' : 'var(--danger)'

  return (
    <div style={{ display: 'flex', flexDirection: 'column', gap: 20 }}>
      <div>
        <h1 style={{ margin: 0, fontSize: 22, fontWeight: 700, letterSpacing: '-0.02em' }}>SQL Query Interface</h1>
        <p style={{ margin: '4px 0 0', fontSize: 12, color: 'var(--text-muted)' }}>
          Execute SQL against the B+ Tree engine · Ctrl+Enter to run
          {config && <span style={{ marginLeft: 12, fontFamily: 'JetBrains Mono, monospace', color: 'var(--text-dim)' }}>
            order={config.treeOrder} · target&lt;{config.searchTargetMs}ms
          </span>}
        </p>
      </div>

      <div style={{ display: 'grid', gridTemplateColumns: '1fr 220px', gap: 16, alignItems: 'start' }}>
        {/* ── Editor + Results ─────────────────────────────── */}
        <div style={{ display: 'flex', flexDirection: 'column', gap: 14 }}>

          {/* Editor */}
          <div style={{ background: 'var(--bg-card)', border: '1px solid var(--border)', borderRadius: 12, overflow: 'hidden' }}>
            {/* Editor chrome */}
            <div style={{
              display: 'flex', alignItems: 'center', gap: 8,
              padding: '10px 14px',
              background: 'var(--bg-secondary)',
              borderBottom: '1px solid var(--border)',
            }}>
              <div style={{ display: 'flex', gap: 6 }}>
                <span style={{ width: 10, height: 10, borderRadius: '50%', background: '#ff5f56', display: 'block' }} />
                <span style={{ width: 10, height: 10, borderRadius: '50%', background: '#ffbd2e', display: 'block' }} />
                <span style={{ width: 10, height: 10, borderRadius: '50%', background: '#27c93f', display: 'block' }} />
              </div>
              <Terminal size={13} color="var(--accent)" />
              <span style={{ fontSize: 11, color: 'var(--text-muted)', fontFamily: 'JetBrains Mono, monospace' }}>
                btree-sql
              </span>
            </div>

            <textarea
              value={sql}
              onChange={e => setSql(e.target.value)}
              onKeyDown={handleKey}
              rows={6}
              placeholder="SELECT * FROM users WHERE id = 1"
              style={{
                width: '100%', resize: 'vertical', display: 'block',
                background: '#020810', color: '#c8d8f0',
                fontFamily: 'JetBrains Mono, monospace', fontSize: 13,
                padding: '16px', border: 'none', outline: 'none',
                lineHeight: 1.6,
              }}
            />

            {/* Status bar */}
            <div style={{
              display: 'flex', alignItems: 'center', justifyContent: 'space-between',
              padding: '8px 14px',
              borderTop: '1px solid var(--border)',
              background: 'var(--bg-secondary)',
            }}>
              <div style={{ display: 'flex', alignItems: 'center', gap: 14 }}>
                <span style={{ fontSize: 11, color: 'var(--text-dim)', fontFamily: 'JetBrains Mono, monospace' }}>
                  <Hash size={10} style={{ verticalAlign: 'middle', marginRight: 3 }} />
                  {sql.length} chars
                </span>
                {latencyMs != null && (
                  <span style={{ fontSize: 11, color: latencyColor, fontFamily: 'JetBrains Mono, monospace', fontWeight: 600 }}>
                    <Clock size={10} style={{ verticalAlign: 'middle', marginRight: 3 }} />
                    {latencyMs.toFixed(1)}ms {latencyMs < targetMs ? '✓' : `(target <${targetMs}ms)`}
                  </span>
                )}
              </div>
              <button className="btn btn-primary" onClick={run} disabled={loading}>
                <Zap size={13} />
                {loading ? 'Running…' : 'Execute'}
              </button>
            </div>
          </div>

          {/* Results */}
          {result && (
            <div className="animate-fade-in" style={{ background: 'var(--bg-card)', border: '1px solid var(--border)', borderRadius: 12, padding: '16px' }}>
              <div style={{ display: 'flex', alignItems: 'center', gap: 10, marginBottom: 14 }}>
                <span className={`badge ${result.success ? 'badge-success' : 'badge-danger'}`}>
                  {result.success ? '✓ OK' : '✗ Error'}
                </span>
                <span style={{ fontSize: 12, color: 'var(--text-muted)' }}>{result.message}</span>
              </div>

              {result.plan && <PlanTree plan={result.plan} />}

              {result.rows?.length > 0 && (
                <div style={{ overflowX: 'auto', borderRadius: 8, border: '1px solid var(--border)' }}>
                  <table className="data-table">
                    <thead>
                      <tr>
                        {Object.keys(result.rows[0]).map(col => (
                          <th key={col}>{col}</th>
                        ))}
                      </tr>
                    </thead>
                    <tbody>
                      {result.rows.map((row, i) => (
                        <tr key={i}>
                          {Object.values(row).map((val, j) => (
                            <td key={j}>{String(val)}</td>
                          ))}
                        </tr>
                      ))}
                    </tbody>
                  </table>
                  <div style={{ padding: '8px 14px', fontSize: 11, color: 'var(--text-muted)', borderTop: '1px solid var(--divider)', fontFamily: 'JetBrains Mono, monospace' }}>
                    {result.rows.length} row(s) returned
                  </div>
                </div>
              )}

              {result.rows?.length === 0 && !result.plan && (
                <p style={{ fontSize: 12, color: 'var(--text-muted)', margin: 0 }}>No rows returned.</p>
              )}
            </div>
          )}
        </div>

        {/* ── Sidebar ──────────────────────────────────────── */}
        <div style={{ display: 'flex', flexDirection: 'column', gap: 12 }}>
          <div style={{ background: 'var(--bg-card)', border: '1px solid var(--border)', borderRadius: 12, padding: '14px' }}>
            <p className="section-label" style={{ marginBottom: 12 }}>Example Queries</p>
            <div style={{ display: 'flex', flexDirection: 'column', gap: 3 }}>
              {EXAMPLE_QUERIES.map((q, i) => (
                <button key={i} onClick={() => setSql(q.sql)}
                  style={{
                    display: 'flex', alignItems: 'center', gap: 8,
                    textAlign: 'left', padding: '7px 8px', borderRadius: 6,
                    border: 'none', cursor: 'pointer',
                    background: 'transparent',
                    transition: 'background 0.15s',
                  }}
                  onMouseEnter={e => (e.currentTarget.style.background = 'var(--bg-card-hover)')}
                  onMouseLeave={e => (e.currentTarget.style.background = 'transparent')}>
                  <span style={{ fontSize: 9, fontWeight: 700, padding: '2px 5px', borderRadius: 4, background: 'var(--divider)', color: LABEL_COLORS[q.label] ?? 'var(--accent)' }}>
                    {q.label}
                  </span>
                  <span style={{ fontSize: 11, color: 'var(--text-muted)', fontFamily: 'JetBrains Mono, monospace', overflow: 'hidden', textOverflow: 'ellipsis', whiteSpace: 'nowrap' }}>
                    {q.sql.slice(q.label.length + 1, 44)}{q.sql.length > 44 ? '…' : ''}
                  </span>
                </button>
              ))}
            </div>
          </div>

          {history.length > 0 && (
            <div style={{ background: 'var(--bg-card)', border: '1px solid var(--border)', borderRadius: 12, padding: '14px' }}>
              <div style={{ display: 'flex', alignItems: 'center', justifyContent: 'space-between', marginBottom: 12 }}>
                <p className="section-label">History</p>
                <button onClick={() => setHistory([])} style={{ fontSize: 10, color: 'var(--text-dim)', background: 'none', border: 'none', cursor: 'pointer' }}>clear</button>
              </div>
              <div style={{ display: 'flex', flexDirection: 'column', gap: 2 }}>
                {history.map((q, i) => (
                  <button key={i} onClick={() => setSql(q)}
                    style={{
                      textAlign: 'left', padding: '6px 8px', borderRadius: 6,
                      border: 'none', cursor: 'pointer', background: 'transparent',
                      fontSize: 11, color: 'var(--text-dim)',
                      fontFamily: 'JetBrains Mono, monospace',
                      overflow: 'hidden', textOverflow: 'ellipsis', whiteSpace: 'nowrap',
                      transition: 'color 0.15s, background 0.15s',
                    }}
                    onMouseEnter={e => { (e.currentTarget as HTMLElement).style.color = 'var(--text-primary)'; (e.currentTarget as HTMLElement).style.background = 'var(--bg-card-hover)' }}
                    onMouseLeave={e => { (e.currentTarget as HTMLElement).style.color = 'var(--text-dim)'; (e.currentTarget as HTMLElement).style.background = 'transparent' }}>
                    {q.length > 44 ? q.slice(0, 42) + '…' : q}
                  </button>
                ))}
              </div>
            </div>
          )}
        </div>
      </div>
    </div>
  )
}
