import { useEffect, useState, useCallback } from 'react'
import { getStats, triggerCheckpoint, resetBloom, getConfig } from '../lib/api'
import { StatCard, GaugeCard } from '../components/StatCard'
import { RefreshCw, Zap, RotateCcw, Database, HardDrive, Filter, List, ArrowRightLeft } from 'lucide-react'

interface FullStats {
  bufferPool:   { hitCount: number; missCount: number; evictionCount: number; hitRate: string; poolSize: number; capacity: number }
  wal:          { walSizeBytes: number; writeAmplificationBytes: number }
  storage:      { pageCount: number; pageSizeBytes: number; totalBytes: number }
  bloomFilter:  { insertCount: number; savedLookupPct: string; estimatedFpr: string; memoryKB: string }
  freePageList: { freePages: number; totalFreed: number; totalRecycled: number; reuseRatePct: string }
  transactions: { activeTxns: number; totalBegins: number; totalCommits: number; totalRollbacks: number; totalTimeouts: number; commitRate: string }
}

function fmt(b: number) {
  if (b < 1024) return b + ' B'
  if (b < 1024 ** 2) return (b / 1024).toFixed(1) + ' KB'
  if (b < 1024 ** 3) return (b / 1024 ** 2).toFixed(2) + ' MB'
  return (b / 1024 ** 3).toFixed(3) + ' GB'
}

function Section({ icon: Icon, title }: { icon: any; title: string }) {
  return (
    <div style={{ display: 'flex', alignItems: 'center', gap: 8, margin: '8px 0', paddingBottom: 8, borderBottom: '1px solid var(--divider)' }}>
      <Icon size={14} color="var(--text-dim)" />
      <span className="section-label" style={{ color: 'var(--accent)' }}>{title}</span>
    </div>
  )
}

export default function StatsPage() {
  const [stats,     setStats]     = useState<FullStats | null>(null)
  const [config,    setConfig]    = useState<any>(null)
  const [loading,   setLoading]   = useState(false)
  const [lastFetch, setLastFetch] = useState<Date | null>(null)
  const [refreshSec, setRefreshSec] = useState(5)
  const [checkpointing, setCheckpointing] = useState(false)
  const [lastCkpt,      setLastCkpt]      = useState<any>(null)
  const [showRaw, setShowRaw] = useState(false)

  const fetchAll = useCallback(async () => {
    setLoading(true)
    try {
      const [s, c] = await Promise.all([getStats(), getConfig()])
      setStats(s); setConfig(c); setLastFetch(new Date())
    } catch { /* engine offline */ }
    finally { setLoading(false) }
  }, [])

  useEffect(() => {
    fetchAll()
    if (refreshSec <= 0) return
    const id = setInterval(fetchAll, refreshSec * 1000)
    return () => clearInterval(id)
  }, [fetchAll, refreshSec])

  const doCheckpoint = async () => {
    setCheckpointing(true)
    try { const r = await triggerCheckpoint(); setLastCkpt(r) }
    finally { setCheckpointing(false); fetchAll() }
  }
  const doBloomReset = async () => { await resetBloom(); fetchAll() }

  const bp  = stats?.bufferPool
  const wal = stats?.wal
  const st  = stats?.storage
  const bl  = stats?.bloomFilter
  const fl  = stats?.freePageList
  const tx  = stats?.transactions

  const hitPct  = bp ? parseFloat(bp.hitRate) * 100 : 0
  const poolPct = bp ? (bp.poolSize / (bp.capacity || 1)) * 100 : 0
  const pageSize = st?.pageSizeBytes ?? config?.pageSize ?? 4096

  return (
    <div style={{ display: 'flex', flexDirection: 'column', gap: 24 }}>
      {/* Header */}
      <div style={{ display: 'flex', flexWrap: 'wrap', alignItems: 'flex-start', gap: 16 }}>
        <div style={{ flex: 1 }}>
          <h1 style={{ margin: 0, fontSize: 22, fontWeight: 700, letterSpacing: '-0.02em' }}>Engine Statistics</h1>
          <p style={{ margin: '4px 0 0', fontSize: 12, color: 'var(--text-muted)' }}>
            Live telemetry from the B+ Tree engine
            {lastFetch && <span style={{ marginLeft: 8, fontFamily: 'JetBrains Mono, monospace', color: 'var(--text-dim)' }}>· {lastFetch.toLocaleTimeString()}</span>}
          </p>
        </div>

        <div style={{ display: 'flex', alignItems: 'center', gap: 8, flexWrap: 'wrap' }}>
          <label style={{ display: 'flex', alignItems: 'center', gap: 6, fontSize: 11, color: 'var(--text-muted)' }}>
            Auto-refresh
            <select value={refreshSec} onChange={e => setRefreshSec(Number(e.target.value))} className="input" style={{ width: 70, padding: '4px 8px', fontSize: 11 }}>
              <option value={1}>1s</option><option value={3}>3s</option>
              <option value={5}>5s</option><option value={10}>10s</option>
              <option value={0}>off</option>
            </select>
          </label>
          <button className="btn btn-success" onClick={doCheckpoint} disabled={checkpointing}>
            <Zap size={12} /> {checkpointing ? 'Flushing…' : 'Checkpoint'}
          </button>
          <button className="btn btn-ghost" onClick={fetchAll} disabled={loading}>
            <RefreshCw size={12} className={loading ? 'animate-spin' : ''} /> Refresh
          </button>
        </div>
      </div>

      {/* Config strip */}
      {config && (
        <div style={{ display: 'flex', flexWrap: 'wrap', gap: 20, background: 'var(--bg-secondary)', border: '1px solid var(--border)', borderRadius: 8, padding: '10px 16px', fontSize: 11, fontFamily: 'JetBrains Mono, monospace', color: 'var(--text-muted)' }}>
          {[['page_size',`${config.pageSize}B`],['buffer_pool',`${config.bufferPoolCapacity}pg`],['tree_order',config.treeOrder],['min_keys',config.treeMinKeys],['search_target',`<${config.searchTargetMs}ms`],['port',config.serverPort]].map(([k,v]) => (
            <span key={k}><span style={{ color: 'var(--text-dim)' }}>{k}=</span><span style={{ color: 'var(--accent)' }}>{v}</span></span>
          ))}
        </div>
      )}

      {/* Checkpoint banner */}
      {lastCkpt && (
        <div style={{ background: '#002215', border: '1px solid #003d28', borderRadius: 8, padding: '10px 14px', fontSize: 12, color: 'var(--success)', fontFamily: 'JetBrains Mono, monospace' }}>
          ✓ Checkpoint #{lastCkpt.checkpointNumber} — reclaimed {fmt(lastCkpt.bytesReclaimed ?? 0)} in {lastCkpt.durationMs}ms
        </div>
      )}

      {!stats && (
        <div style={{ textAlign: 'center', padding: '80px 0', color: 'var(--text-muted)' }}>
          {loading ? 'Fetching engine stats…' : 'Engine offline or not reachable.'}
        </div>
      )}

      {stats && (
        <>
          {/* Gauges */}
          <div style={{ display: 'grid', gridTemplateColumns: 'repeat(auto-fit, minmax(140px, 1fr))', gap: 14 }}>
            <GaugeCard label="Hit Rate"   pct={hitPct}  color="var(--accent)" />
            <GaugeCard label="Pool Usage" pct={poolPct} color="var(--purple)" />
          </div>

          {/* Buffer Pool */}
          <div>
            <Section icon={Database} title="Buffer Pool" />
            <div style={{ display: 'grid', gridTemplateColumns: 'repeat(auto-fit, minmax(140px,1fr))', gap: 12 }}>
              <StatCard label="Hits"      value={bp?.hitCount.toLocaleString() ?? '—'}      color="var(--success)" />
              <StatCard label="Misses"    value={bp?.missCount.toLocaleString() ?? '—'}     color="var(--warning)" />
              <StatCard label="Evictions" value={bp?.evictionCount.toLocaleString() ?? '—'} color="var(--danger)" />
              <StatCard label="Hit Rate"  value={hitPct.toFixed(2)} unit="%" color="var(--accent)" />
            </div>
          </div>

          {/* WAL */}
          <div>
            <Section icon={HardDrive} title="Write-Ahead Log" />
            <div style={{ display: 'grid', gridTemplateColumns: '1fr 1fr', gap: 12 }}>
              <StatCard label="WAL Size"           value={fmt(wal?.walSizeBytes ?? 0)}            color="var(--warning)" />
              <StatCard label="Write Amplification" value={fmt(wal?.writeAmplificationBytes ?? 0)} color="var(--danger)"
                subtitle={`vs ${fmt((st?.pageCount ?? 0) * pageSize)} data`} />
            </div>
          </div>

          {/* Storage */}
          <div>
            <Section icon={HardDrive} title="Storage" />
            <div style={{ display: 'grid', gridTemplateColumns: 'repeat(3, 1fr)', gap: 12 }}>
              <StatCard label="Page Count"    value={st?.pageCount.toLocaleString() ?? '—'} color="var(--purple)" />
              <StatCard label="Page Size"     value={pageSize} unit="bytes"                  color="var(--text-muted)" />
              <StatCard label="Total on Disk" value={fmt(st?.totalBytes ?? 0)}               color="#c084fc" />
            </div>
          </div>

          {/* Bloom Filter */}
          <div>
            <Section icon={Filter} title="Bloom Filter" />
            <div style={{ display: 'grid', gridTemplateColumns: 'repeat(auto-fit, minmax(140px,1fr))', gap: 12 }}>
              <StatCard label="Keys Tracked"    value={bl?.insertCount.toLocaleString() ?? '—'} color="var(--accent)" />
              <StatCard label="Saved Lookups"   value={bl?.savedLookupPct ?? '—'} unit="%"      color="var(--success)" subtitle="disk I/O skipped" />
              <StatCard label="Est. False+ Rate" value={bl?.estimatedFpr ?? '—'}               color="var(--warning)" />
              <StatCard label="Filter Memory"    value={bl?.memoryKB ?? '—'} unit="KB"          color="var(--text-muted)" />
            </div>
            <div style={{ marginTop: 8, display: 'flex', justifyContent: 'flex-end' }}>
              <button className="btn btn-ghost" onClick={doBloomReset}>
                <RotateCcw size={12} /> Reset Filter
              </button>
            </div>
          </div>

          {/* Free Page List */}
          <div>
            <Section icon={List} title="Free Page List" />
            <div style={{ display: 'grid', gridTemplateColumns: 'repeat(auto-fit, minmax(140px,1fr))', gap: 12 }}>
              <StatCard label="Free Pages"    value={fl?.freePages.toLocaleString() ?? '—'}     color="var(--purple)" />
              <StatCard label="Total Freed"   value={fl?.totalFreed.toLocaleString() ?? '—'}    color="var(--danger)" />
              <StatCard label="Total Recycled" value={fl?.totalRecycled.toLocaleString() ?? '—'} color="var(--success)" />
              <StatCard label="Reuse Rate"    value={fl?.reuseRatePct ?? '—'} unit="%"          color="var(--accent)" />
            </div>
          </div>

          {/* Transactions */}
          <div>
            <Section icon={ArrowRightLeft} title="Transactions" />
            <div style={{ display: 'grid', gridTemplateColumns: 'repeat(auto-fit, minmax(140px,1fr))', gap: 12 }}>
              <StatCard label="Active Now"  value={tx?.activeTxns ?? '—'}               color="var(--warning)" />
              <StatCard label="Total Begun" value={tx?.totalBegins.toLocaleString() ?? '—'} color="var(--text-muted)" />
              <StatCard label="Committed"   value={tx?.totalCommits.toLocaleString() ?? '—'} color="var(--success)" />
              <StatCard label="Rolled Back" value={tx?.totalRollbacks.toLocaleString() ?? '—'} color="var(--danger)" />
              <StatCard label="Timed Out"   value={tx?.totalTimeouts.toLocaleString() ?? '—'} color="var(--warning)" />
              <StatCard label="Commit Rate" value={tx?.commitRate ?? '—'}               color="var(--accent)" />
            </div>
          </div>

          {/* Raw JSON */}
          <div style={{ border: '1px solid var(--border)', borderRadius: 10, overflow: 'hidden' }}>
            <button onClick={() => setShowRaw(v => !v)}
              style={{ width: '100%', textAlign: 'left', padding: '12px 16px', background: 'var(--bg-card)', border: 'none', cursor: 'pointer', fontSize: 12, color: 'var(--text-muted)', display: 'flex', alignItems: 'center', gap: 8 }}>
              <span style={{ fontSize: 10 }}>{showRaw ? '▼' : '▶'}</span>
              <span style={{ fontFamily: 'JetBrains Mono, monospace' }}>Raw JSON — /api/stats</span>
            </button>
            {showRaw && (
              <pre style={{ margin: 0, padding: 16, background: '#020810', color: 'var(--text-muted)', fontSize: 11, fontFamily: 'JetBrains Mono, monospace', overflowX: 'auto' }}>
                {JSON.stringify(stats, null, 2)}
              </pre>
            )}
          </div>
        </>
      )}
    </div>
  )
}
