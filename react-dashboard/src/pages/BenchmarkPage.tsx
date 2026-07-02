import {
  LineChart, Line, XAxis, YAxis, CartesianGrid,
  Tooltip, ResponsiveContainer, Legend, ReferenceLine, Area, AreaChart
} from 'recharts'
import { useBenchmarkWS } from '../hooks/useBenchmarkWS'
import { useEngineConfig } from '../hooks/useEngineConfig'
import { startBenchmark, getStats } from '../lib/api'
import { StatCard } from '../components/StatCard'
import { useState, useEffect, useRef } from 'react'
import { Activity, Cpu, Zap, RefreshCw } from 'lucide-react'

const CustomTooltip = ({ active, payload, label }: any) => {
  if (!active || !payload?.length) return null
  return (
    <div style={{ background: 'var(--bg-card)', border: '1px solid var(--border-bright)', borderRadius: 8, padding: '10px 14px', fontSize: 12 }}>
      <p style={{ color: 'var(--text-muted)', marginBottom: 6 }}>Sample #{label}</p>
      {payload.map((p: any) => (
        <p key={p.name} style={{ color: p.color, margin: '2px 0', fontFamily: 'JetBrains Mono, monospace' }}>
          {p.name}: <strong>{p.value}</strong>
        </p>
      ))}
    </div>
  )
}

export default function BenchmarkPage() {
  const { metrics, latest, connected, clearData } = useBenchmarkWS()
  const { config, loading: cfgLoading }           = useEngineConfig()
  const [customOps, setCustomOps]   = useState('')
  const [running, setRunning]       = useState<string | null>(null)
  const [error, setError]           = useState<string | null>(null)
  const [pollStats, setPollStats]   = useState<any>(null)
  const pollRef = useRef<ReturnType<typeof setInterval> | null>(null)

  const searchTarget = latest?.searchTargetMs ?? config?.searchTargetMs ?? 2.0
  const poolCapacity = latest?.poolCapacity   ?? config?.bufferPoolCapacity ?? 256

  useEffect(() => {
    if (running) {
      pollRef.current = setInterval(async () => {
        try { const s = await getStats(); setPollStats(s) } catch {}
      }, 1000)
    } else {
      if (pollRef.current) clearInterval(pollRef.current)
    }
    return () => { if (pollRef.current) clearInterval(pollRef.current) }
  }, [running])

  const handleStart = async (type: string) => {
    setError(null); clearData(); setPollStats(null)
    if (!connected) { setError('WebSocket not connected — please wait a moment.'); return }
    setRunning(type)
    try {
      const count = customOps ? parseInt(customOps, 10) : undefined
      await startBenchmark(type, count)
    } catch (e: any) {
      setError('Failed to start: ' + (e?.message ?? 'network error'))
      setRunning(null)
    }
  }

  useEffect(() => {
    if (running && latest && latest.progressPct >= 100) setRunning(null)
  }, [latest, running])

  const chartData = metrics.slice(-150).map((m, i) => ({
    i,
    insert:   +m.avgInsertMs.toFixed(3),
    search:   +m.avgSearchMs.toFixed(3),
    hitRate:  +(m.hitRate * 100).toFixed(1),
    walMB:    +(m.walBytes / 1e6).toFixed(2),
    eviction: m.evictionCount,
    pool:     m.poolSize,
  }))

  const hitRatePct = latest
    ? (latest.hitRate * 100).toFixed(1)
    : pollStats?.bufferPool?.hitRate != null ? (pollStats.bufferPool.hitRate * 100).toFixed(1) : '—'
  const walMB    = latest ? (latest.walBytes / 1e6).toFixed(2) : '—'
  const progress = latest ? latest.progressPct.toFixed(1) : '0'

  const gridStroke = '#0f2540'
  const axisStyle  = { fontSize: 10, fill: 'var(--text-muted)' }

  return (
    <div style={{ display: 'flex', flexDirection: 'column', gap: 24 }}>

      {/* ── Page header ──────────────────────────────────────── */}
      <div style={{ display: 'flex', flexWrap: 'wrap', alignItems: 'flex-start', gap: 16 }}>
        <div style={{ flex: 1 }}>
          <h1 style={{ margin: 0, fontSize: 22, fontWeight: 700, letterSpacing: '-0.02em' }}>
            Live Benchmark
          </h1>
          <p style={{ margin: '4px 0 0', fontSize: 12, color: 'var(--text-muted)' }}>
            Real-time insert &amp; search latency streamed over WebSocket
          </p>
        </div>

        {/* Controls */}
        <div style={{ display: 'flex', flexWrap: 'wrap', alignItems: 'center', gap: 8 }}>
          <div style={{ display: 'flex', alignItems: 'center', gap: 6 }}>
            <span className={connected ? 'dot-live' : 'dot-dead'} />
            <span style={{ fontSize: 11, color: 'var(--text-muted)', fontFamily: 'JetBrains Mono, monospace' }}>
              {connected ? 'WS connected' : 'Connecting…'}
            </span>
          </div>

          <input
            type="number"
            value={customOps}
            onChange={e => setCustomOps(e.target.value)}
            placeholder={`ops (default ${config?.benchmarkTotalOps?.toLocaleString() ?? '10,000'})`}
            className="input"
            style={{ width: 200 }}
          />

          <button className="btn btn-ghost" onClick={clearData}>
            <RefreshCw size={12} /> Clear
          </button>

          {(['sequential', 'random', 'full'] as const).map(type => (
            <button
              key={type}
              className={`btn ${type === 'sequential' ? 'btn-blue' : type === 'random' ? 'btn-purple' : 'btn-success'}`}
              onClick={() => handleStart(type)}
              disabled={!!running || !connected}>
              {type === 'sequential' ? <Activity size={12} /> : type === 'random' ? <Zap size={12} /> : <Cpu size={12} />}
              {running === type ? 'Running…' : type.charAt(0).toUpperCase() + type.slice(1)}
            </button>
          ))}
        </div>
      </div>

      {/* ── Banners ──────────────────────────────────────────── */}
      {error && (
        <div style={{ background: '#1a0508', border: '1px solid #550a15', borderRadius: 8, padding: '10px 14px', fontSize: 13, color: 'var(--danger)' }}>
          ⚠ {error}
        </div>
      )}
      {!connected && (
        <div style={{ background: '#0a0d12', border: '1px solid var(--border)', borderRadius: 8, padding: '10px 14px', fontSize: 12, color: 'var(--text-muted)' }}>
          Connecting to WebSocket at <code style={{ color: 'var(--accent)' }}>localhost:8090</code> — benchmark buttons will activate once connected.
        </div>
      )}
      {running && !latest && connected && (
        <div style={{ background: '#001525', border: '1px solid #0a3d5c', borderRadius: 8, padding: '10px 14px', fontSize: 12, color: 'var(--accent)' }}>
          Benchmark dispatched — awaiting first WebSocket metrics…
          {pollStats && <span style={{ marginLeft: 8, color: 'var(--text-muted)' }}>(polling /api/stats as fallback)</span>}
        </div>
      )}

      {/* ── Progress ─────────────────────────────────────────── */}
      {latest && latest.progressPct < 100 && (
        <div>
          <div style={{ display: 'flex', justifyContent: 'space-between', marginBottom: 6, fontSize: 11, color: 'var(--text-muted)', fontFamily: 'JetBrains Mono, monospace' }}>
            <span>{latest.opsCompleted.toLocaleString()} / {latest.totalOps.toLocaleString()} ops · {latest.phase}</span>
            <span>{progress}%</span>
          </div>
          <div className="progress-bar">
            <div className="progress-fill" style={{ width: `${progress}%` }} />
          </div>
        </div>
      )}

      {/* ── Engine config strip ──────────────────────────────── */}
      {config && (
        <div style={{
          display: 'flex', flexWrap: 'wrap', gap: 20,
          background: 'var(--bg-secondary)', border: '1px solid var(--border)',
          borderRadius: 8, padding: '10px 16px',
          fontSize: 11, fontFamily: 'JetBrains Mono, monospace', color: 'var(--text-muted)',
        }}>
          {[
            ['page_size', `${config.pageSize}B`],
            ['buffer_pool', `${config.bufferPoolCapacity}pg`],
            ['tree_order', config.treeOrder],
            ['min_keys', config.treeMinKeys],
            ['search_target', `<${config.searchTargetMs}ms`],
            ['report_every', `${config.benchmarkReportInterval.toLocaleString()} ops`],
          ].map(([k, v]) => (
            <span key={k}><span style={{ color: 'var(--text-dim)' }}>{k}=</span><span style={{ color: 'var(--accent)' }}>{v}</span></span>
          ))}
        </div>
      )}

      {/* ── KPI Row ──────────────────────────────────────────── */}
      <div style={{ display: 'grid', gridTemplateColumns: 'repeat(auto-fit, minmax(160px, 1fr))', gap: 14 }}>
        <StatCard label="Avg Insert" value={latest?.avgInsertMs.toFixed(3) ?? (pollStats?.benchmark?.avgInsertMs?.toFixed(3) ?? '—')} unit="ms" color="var(--accent)" icon={<Activity size={14} />} />
        <StatCard
          label="Avg Search"
          value={latest?.avgSearchMs.toFixed(3) ?? '—'}
          unit="ms"
          color={latest ? (latest.avgSearchMs < searchTarget ? 'var(--success)' : 'var(--danger)') : 'var(--accent)'}
          subtitle={latest ? (latest.avgSearchMs < searchTarget ? `✓ under ${searchTarget}ms` : `⚠ over ${searchTarget}ms`) : undefined}
          icon={<Zap size={14} />}
        />
        <StatCard label="Hit Rate"    value={hitRatePct} unit="%" color="var(--purple)"
          subtitle={`${latest?.poolSize ?? pollStats?.bufferPool?.poolSize ?? '—'} / ${poolCapacity} pages`} />
        <StatCard label="WAL Written" value={walMB} unit="MB" color="var(--warning)"
          subtitle={`${latest?.evictionCount?.toLocaleString() ?? '—'} evictions`} />
      </div>

      {/* ── Charts ───────────────────────────────────────────── */}
      <div style={{ background: 'var(--bg-card)', border: '1px solid var(--border)', borderRadius: 12, padding: '20px 18px' }}>
        <div style={{ marginBottom: 14 }}>
          <p style={{ margin: 0, fontSize: 13, fontWeight: 600, color: 'var(--text-primary)' }}>Insert &amp; Search Latency</p>
          <p style={{ margin: '2px 0 0', fontSize: 11, color: 'var(--text-muted)', fontFamily: 'JetBrains Mono, monospace' }}>milliseconds · last 150 samples</p>
        </div>
        {chartData.length === 0
          ? <div style={{ height: 220, display: 'flex', alignItems: 'center', justifyContent: 'center' }}>
              <p style={{ color: 'var(--text-dim)', fontSize: 13 }}>
                {connected ? 'Click Sequential, Random, or Full to start a benchmark' : 'Awaiting WebSocket connection…'}
              </p>
            </div>
          : <ResponsiveContainer width="100%" height={220}>
              <AreaChart data={chartData}>
                <defs>
                  <linearGradient id="insertGrad" x1="0" y1="0" x2="0" y2="1">
                    <stop offset="0%" stopColor="var(--accent)" stopOpacity={0.2} />
                    <stop offset="100%" stopColor="var(--accent)" stopOpacity={0} />
                  </linearGradient>
                  <linearGradient id="searchGrad" x1="0" y1="0" x2="0" y2="1">
                    <stop offset="0%" stopColor="var(--success)" stopOpacity={0.2} />
                    <stop offset="100%" stopColor="var(--success)" stopOpacity={0} />
                  </linearGradient>
                </defs>
                <CartesianGrid strokeDasharray="3 3" stroke={gridStroke} />
                <XAxis dataKey="i" stroke="none" tick={axisStyle} />
                <YAxis stroke="none" tick={axisStyle} />
                <Tooltip content={<CustomTooltip />} />
                <Legend iconType="circle" iconSize={8} wrapperStyle={{ fontSize: 11 }} />
                <ReferenceLine y={searchTarget} stroke="var(--warning)" strokeDasharray="4 4"
                  label={{ value: `${searchTarget}ms`, fill: 'var(--warning)', fontSize: 10 }} />
                <Area type="monotone" dataKey="insert" stroke="var(--accent)" fill="url(#insertGrad)" dot={false} name="Insert ms" strokeWidth={2} />
                <Area type="monotone" dataKey="search" stroke="var(--success)" fill="url(#searchGrad)" dot={false} name="Search ms" strokeWidth={2} />
              </AreaChart>
            </ResponsiveContainer>
        }
      </div>

      <div style={{ display: 'grid', gridTemplateColumns: '1fr 1fr', gap: 16 }}>
        <div style={{ background: 'var(--bg-card)', border: '1px solid var(--border)', borderRadius: 12, padding: '20px 18px' }}>
          <p style={{ margin: '0 0 12px', fontSize: 13, fontWeight: 600 }}>Buffer Pool Hit Rate</p>
          <ResponsiveContainer width="100%" height={160}>
            <AreaChart data={chartData}>
              <defs>
                <linearGradient id="hitGrad" x1="0" y1="0" x2="0" y2="1">
                  <stop offset="0%" stopColor="var(--purple)" stopOpacity={0.25} />
                  <stop offset="100%" stopColor="var(--purple)" stopOpacity={0} />
                </linearGradient>
              </defs>
              <CartesianGrid strokeDasharray="3 3" stroke={gridStroke} />
              <XAxis dataKey="i" stroke="none" tick={axisStyle} />
              <YAxis domain={[0, 100]} stroke="none" tick={axisStyle} />
              <Tooltip content={<CustomTooltip />} />
              <Area type="monotone" dataKey="hitRate" stroke="var(--purple)" fill="url(#hitGrad)" dot={false} strokeWidth={2} name="Hit %" />
            </AreaChart>
          </ResponsiveContainer>
        </div>

        <div style={{ background: 'var(--bg-card)', border: '1px solid var(--border)', borderRadius: 12, padding: '20px 18px' }}>
          <p style={{ margin: '0 0 12px', fontSize: 13, fontWeight: 600 }}>WAL Growth (MB)</p>
          <ResponsiveContainer width="100%" height={160}>
            <AreaChart data={chartData}>
              <defs>
                <linearGradient id="walGrad" x1="0" y1="0" x2="0" y2="1">
                  <stop offset="0%" stopColor="var(--warning)" stopOpacity={0.25} />
                  <stop offset="100%" stopColor="var(--warning)" stopOpacity={0} />
                </linearGradient>
              </defs>
              <CartesianGrid strokeDasharray="3 3" stroke={gridStroke} />
              <XAxis dataKey="i" stroke="none" tick={axisStyle} />
              <YAxis stroke="none" tick={axisStyle} />
              <Tooltip content={<CustomTooltip />} />
              <Area type="monotone" dataKey="walMB" stroke="var(--warning)" fill="url(#walGrad)" dot={false} strokeWidth={2} name="WAL MB" />
            </AreaChart>
          </ResponsiveContainer>
        </div>
      </div>

      <div style={{ background: 'var(--bg-card)', border: '1px solid var(--border)', borderRadius: 12, padding: '20px 18px' }}>
        <p style={{ margin: '0 0 12px', fontSize: 13, fontWeight: 600 }}>Pool Fill &amp; Evictions</p>
        <ResponsiveContainer width="100%" height={160}>
          <LineChart data={chartData}>
            <CartesianGrid strokeDasharray="3 3" stroke={gridStroke} />
            <XAxis dataKey="i" stroke="none" tick={axisStyle} />
            <YAxis yAxisId="pool" domain={[0, poolCapacity]} stroke="none" tick={axisStyle} />
            <YAxis yAxisId="evict" orientation="right" stroke="none" tick={axisStyle} />
            <Tooltip content={<CustomTooltip />} />
            <Legend iconType="circle" iconSize={8} wrapperStyle={{ fontSize: 11 }} />
            <Line yAxisId="pool"  type="monotone" dataKey="pool"     stroke="#818cf8" dot={false} strokeWidth={2} name="Pool pages" />
            <Line yAxisId="evict" type="monotone" dataKey="eviction" stroke="var(--danger)" dot={false} strokeWidth={2} name="Evictions" />
          </LineChart>
        </ResponsiveContainer>
      </div>
    </div>
  )
}
