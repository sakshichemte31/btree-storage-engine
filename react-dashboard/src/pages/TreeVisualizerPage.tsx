import { useState, useEffect, useCallback, useRef } from 'react'
import { RefreshCw, ZoomIn, ZoomOut, Maximize2 } from 'lucide-react'

interface TreeNode {
  pageId:     number
  type:       'LEAF' | 'INTERNAL'
  keyCount:   number
  keys:       number[]
  depth:      number
  parentId:   number
  childIds?:  number[]
  nextLeafId?: number
  error?:     string
}

interface TreeEdge {
  from:   number
  to:     number
  label:  string
  type?:  string
}

interface TreeData {
  rootPageId:  number
  totalNodes:  number
  height:      number
  truncated:   boolean
  nodes:       TreeNode[]
  edges:       TreeEdge[]
}

interface TreeStats {
  leafNodes:      number
  internalNodes:  number
  totalNodes:     number
  totalKeys:      number
  avgKeysPerLeaf: string
}

const API = '/api/tree'
const NODE_W = 120
const NODE_H = 52
const H_GAP  = 20
const V_GAP  = 80

async function fetchTree(maxNodes: number): Promise<TreeData> {
  const r = await fetch(`${API}/visualize?maxNodes=${maxNodes}`)
  return r.json()
}

async function fetchStats(): Promise<TreeStats> {
  const r = await fetch(`${API}/stats`)
  return r.json()
}

// ── Layout: assign (x,y) to each node by depth layer ─────────────────────────

function layoutNodes(data: TreeData): Map<number, { x: number; y: number }> {
  const positions = new Map<number, { x: number; y: number }>()
  const byDepth   = new Map<number, number[]>()

  for (const n of data.nodes) {
    const d = n.depth ?? 0
    if (!byDepth.has(d)) byDepth.set(d, [])
    byDepth.get(d)!.push(n.pageId)
  }

  const maxDepth = Math.max(...Array.from(byDepth.keys()), 0)

  for (let d = 0; d <= maxDepth; d++) {
    const ids  = byDepth.get(d) ?? []
    const rowW = ids.length * (NODE_W + H_GAP) - H_GAP
    ids.forEach((id, i) => {
      positions.set(id, {
        x: i * (NODE_W + H_GAP) - rowW / 2,
        y: d * (NODE_H + V_GAP),
      })
    })
  }

  return positions
}

// ── Node card ─────────────────────────────────────────────────────────────────

function NodeCard({ node, x, y, selected, onClick }: {
  node: TreeNode; x: number; y: number; selected: boolean; onClick: () => void
}) {
  const isLeaf  = node.type === 'LEAF'
  const fill    = node.error ? '#450a0a'
                : selected   ? '#1e3a5f'
                : isLeaf     ? '#0f2937'
                :              '#1a1240'
  const stroke  = node.error ? '#ef4444'
                : selected   ? '#38bdf8'
                : isLeaf     ? '#0ea5e9'
                :              '#7c3aed'

  const keyStr = node.keys.slice(0, 5).join(', ') + (node.keys.length > 5 ? '…' : '')

  return (
    <g transform={`translate(${x},${y})`} onClick={onClick} style={{ cursor: 'pointer' }}>
      <rect width={NODE_W} height={NODE_H} rx={6}
            fill={fill} stroke={stroke} strokeWidth={selected ? 2 : 1} />
      {/* Type badge */}
      <text x={6} y={14} fontSize={9} fontFamily="monospace"
            fill={isLeaf ? '#38bdf8' : '#a78bfa'}>
        {isLeaf ? 'LEAF' : 'INTERNAL'} #{node.pageId}
      </text>
      {/* Key count */}
      <text x={NODE_W - 6} y={14} fontSize={9} fontFamily="monospace"
            textAnchor="end" fill="#64748b">
        {node.keyCount}k
      </text>
      {/* Keys preview */}
      <text x={NODE_W / 2} y={32} fontSize={9} fontFamily="monospace"
            textAnchor="middle" fill="#cbd5e1">
        {keyStr || '—'}
      </text>
      {/* Error */}
      {node.error && (
        <text x={NODE_W / 2} y={46} fontSize={8} textAnchor="middle" fill="#f87171">
          {node.error.slice(0, 18)}
        </text>
      )}
    </g>
  )
}

// ── Main page ─────────────────────────────────────────────────────────────────

export default function TreeVisualizerPage() {
  const [treeData,  setTreeData]  = useState<TreeData | null>(null)
  const [treeStats, setTreeStats] = useState<TreeStats | null>(null)
  const [loading,   setLoading]   = useState(false)
  const [selected,  setSelected]  = useState<TreeNode | null>(null)
  const [maxNodes,  setMaxNodes]  = useState(150)
  const [scale,     setScale]     = useState(1)
  const [autoRefresh, setAutoRefresh] = useState(false)
  const [error,     setError]     = useState<string | null>(null)
  const svgRef = useRef<SVGSVGElement>(null)

  const load = useCallback(async () => {
    setLoading(true)
    setError(null)
    try {
      const [td, ts] = await Promise.all([fetchTree(maxNodes), fetchStats()])
      setTreeData(td)
      setTreeStats(ts)
    } catch (e) {
      setError(String(e))
    } finally {
      setLoading(false)
    }
  }, [maxNodes])

  useEffect(() => { load() }, [load])

  useEffect(() => {
    if (!autoRefresh) return
    const id = setInterval(load, 3000)
    return () => clearInterval(id)
  }, [autoRefresh, load])

  const positions = treeData ? layoutNodes(treeData) : new Map()
  const nodeMap   = new Map(treeData?.nodes.map(n => [n.pageId, n]) ?? [])

  // Compute SVG viewBox
  let minX = 0, minY = 0, maxX = 600, maxY = 300
  if (positions.size > 0) {
    const xs = Array.from(positions.values()).map(p => p.x)
    const ys = Array.from(positions.values()).map(p => p.y)
    minX = Math.min(...xs) - 40
    minY = Math.min(...ys) - 20
    maxX = Math.max(...xs) + NODE_W + 40
    maxY = Math.max(...ys) + NODE_H + 40
  }
  const vw = (maxX - minX) * scale
  const vh = (maxY - minY) * scale

  return (
    <div className="flex flex-col gap-4 h-full">
      {/* ── Header ──────────────────────────────────────────────────── */}
      <div style={{ display: "flex", flexWrap: "wrap", alignItems: "flex-start", gap: 16 }}>
        <div style={{ flex: 1 }}><h1 style={{ margin: 0, fontSize: 22, fontWeight: 700, letterSpacing: "-0.02em" }}>B+ Tree Visualizer</h1><p style={{ margin: "4px 0 0", fontSize: 12, color: "var(--text-muted)" }}>Live structural view of the B+ Tree page layout</p></div>

        <label className="text-xs flex items-center gap-2" style={{ color: 'var(--text-muted)' }}>
          Max nodes
          <input type="number" value={maxNodes} min={10} max={500}
            onChange={e => setMaxNodes(Number(e.target.value))}
            className="w-20 px-2 py-1 rounded text-xs"
            style={{ background: '#0f172a', border: '1px solid var(--border)', color: 'var(--text-primary)' }} />
        </label>

        <button onClick={() => setScale(s => Math.min(s + 0.2, 3))}
          className="p-1.5 rounded" style={{ background: 'var(--border)' }}>
          <ZoomIn size={14} style={{ color: 'var(--text-muted)' }} />
        </button>
        <button onClick={() => setScale(s => Math.max(s - 0.2, 0.3))}
          className="p-1.5 rounded" style={{ background: 'var(--border)' }}>
          <ZoomOut size={14} style={{ color: 'var(--text-muted)' }} />
        </button>
        <button onClick={() => setScale(1)}
          className="p-1.5 rounded" style={{ background: 'var(--border)' }}>
          <Maximize2 size={14} style={{ color: 'var(--text-muted)' }} />
        </button>

        <label className="flex items-center gap-2 text-xs" style={{ color: 'var(--text-muted)' }}>
          <input type="checkbox" checked={autoRefresh}
            onChange={e => setAutoRefresh(e.target.checked)} />
          Live (3s)
        </label>

        <button onClick={load} disabled={loading}
          className="flex items-center gap-2 px-3 py-1.5 rounded-lg text-sm font-medium"
          style={{ background: '#0369a1', color: '#e0f2fe', opacity: loading ? 0.6 : 1 }}>
          <RefreshCw size={14} className={loading ? 'animate-spin' : ''} />
          Refresh
        </button>
      </div>

      {/* ── Stats strip ──────────────────────────────────────────────── */}
      {treeStats && (
        <div className="flex flex-wrap gap-6 px-4 py-2 rounded-lg text-xs"
             style={{ background: '#0f172a', border: '1px solid var(--border)', color: 'var(--text-muted)' }}>
          <span>height={treeData?.height ?? '?'}</span>
          <span>leaves=<span style={{ color: '#38bdf8' }}>{treeStats.leafNodes}</span></span>
          <span>internal=<span style={{ color: '#a78bfa' }}>{treeStats.internalNodes}</span></span>
          <span>total_keys=<span style={{ color: '#34d399' }}>{treeStats.totalKeys.toLocaleString()}</span></span>
          <span>avg_keys/leaf={treeStats.avgKeysPerLeaf}</span>
          {treeData?.truncated && (
            <span style={{ color: '#f59e0b' }}>⚠ truncated at {maxNodes} nodes</span>
          )}
        </div>
      )}

      {error && (
        <div className="px-4 py-2 rounded-lg text-sm" style={{ background: '#450a0a', color: '#fca5a5' }}>
          {error} — is the engine running?
        </div>
      )}

      <div className="flex gap-4 flex-1 min-h-0">
        {/* ── SVG Canvas ───────────────────────────────────────────── */}
        <div className="flex-1 rounded-xl overflow-auto"
             style={{ background: '#020817', border: '1px solid var(--border)', minHeight: 400 }}>
          {treeData && positions.size > 0 ? (
            <svg ref={svgRef}
                 width={vw} height={vh}
                 viewBox={`${minX} ${minY} ${maxX - minX} ${maxY - minY}`}
                 style={{ display: 'block' }}>

              {/* Grid dots */}
              <defs>
                <pattern id="grid" x="0" y="0" width="40" height="40" patternUnits="userSpaceOnUse">
                  <circle cx="1" cy="1" r="1" fill="#1e293b" />
                </pattern>
              </defs>
              <rect x={minX} y={minY} width={maxX - minX} height={maxY - minY} fill="url(#grid)" />

              {/* Edges */}
              {treeData.edges.map((edge, i) => {
                const from = positions.get(edge.from)
                const to   = positions.get(edge.to)
                if (!from || !to) return null
                const isSibling = edge.type === 'sibling'
                const x1 = from.x + NODE_W / 2
                const y1 = from.y + NODE_H
                const x2 = to.x   + NODE_W / 2
                const y2 = to.y
                const mx = (x1 + x2) / 2
                const my = (y1 + y2) / 2
                return (
                  <g key={i}>
                    <line x1={x1} y1={y1} x2={x2} y2={y2}
                          stroke={isSibling ? '#334155' : '#1e3a5f'}
                          strokeWidth={isSibling ? 1 : 1.5}
                          strokeDasharray={isSibling ? '4 4' : undefined} />
                    {!isSibling && (
                      <text x={mx + 4} y={my} fontSize={8} fill="#475569" fontFamily="monospace">
                        {edge.label}
                      </text>
                    )}
                  </g>
                )
              })}

              {/* Nodes */}
              {treeData.nodes.map(node => {
                const pos = positions.get(node.pageId)
                if (!pos) return null
                return (
                  <NodeCard key={node.pageId}
                    node={node} x={pos.x} y={pos.y}
                    selected={selected?.pageId === node.pageId}
                    onClick={() => setSelected(selected?.pageId === node.pageId ? null : node)} />
                )
              })}
            </svg>
          ) : (
            <div className="flex items-center justify-center h-64"
                 style={{ color: 'var(--text-muted)' }}>
              {loading ? 'Loading tree…' : 'No tree data — insert some keys first.'}
            </div>
          )}
        </div>

        {/* ── Node inspector ───────────────────────────────────────── */}
        {selected && (
          <div className="w-72 rounded-xl p-4 flex flex-col gap-3 overflow-y-auto"
               style={{ background: 'var(--bg-card)', border: '1px solid var(--border)', flexShrink: 0 }}>
            <div className="flex items-center justify-between">
              <p className="text-sm font-bold">Node Inspector</p>
              <button onClick={() => setSelected(null)} className="text-xs"
                      style={{ color: 'var(--text-muted)' }}>✕</button>
            </div>

            {[
              ['Page ID',    selected.pageId],
              ['Type',       selected.type],
              ['Depth',      selected.depth],
              ['Key Count',  selected.keyCount],
              ['Parent ID',  selected.parentId === -1 ? 'root' : selected.parentId],
              ...(selected.nextLeafId !== undefined
                ? [['Next Leaf', selected.nextLeafId === -1 ? 'none' : selected.nextLeafId]] : []),
            ].map(([label, val]) => (
              <div key={String(label)} className="flex items-start justify-between gap-2 py-1"
                   style={{ borderBottom: '1px solid var(--border)' }}>
                <span className="text-xs" style={{ color: 'var(--text-muted)' }}>{label}</span>
                <span className="text-xs font-mono text-right" style={{ color: 'var(--text-primary)' }}>
                  {String(val)}
                </span>
              </div>
            ))}

            <div>
              <p className="text-xs mb-2" style={{ color: 'var(--text-muted)' }}>
                Keys ({selected.keys.length} shown)
              </p>
              <div className="flex flex-wrap gap-1">
                {selected.keys.map((k, i) => (
                  <span key={i} className="text-xs font-mono px-1.5 py-0.5 rounded"
                        style={{ background: '#0f172a', color: '#38bdf8' }}>
                    {k}
                  </span>
                ))}
              </div>
            </div>

            {selected.childIds && (
              <div>
                <p className="text-xs mb-2" style={{ color: 'var(--text-muted)' }}>
                  Child page IDs
                </p>
                <div className="flex flex-wrap gap-1">
                  {selected.childIds.map((c, i) => (
                    <button key={i}
                      onClick={() => setSelected(nodeMap.get(c) ?? null)}
                      className="text-xs font-mono px-1.5 py-0.5 rounded hover:opacity-80"
                      style={{ background: '#1a1240', color: '#a78bfa' }}>
                      {c}
                    </button>
                  ))}
                </div>
              </div>
            )}
          </div>
        )}
      </div>

      {/* ── Legend ───────────────────────────────────────────────────── */}
      <div className="flex items-center gap-6 text-xs" style={{ color: 'var(--text-muted)' }}>
        <span className="flex items-center gap-2">
          <span className="w-3 h-3 rounded" style={{ background: '#0f2937', border: '1px solid #0ea5e9' }} />
          Leaf node
        </span>
        <span className="flex items-center gap-2">
          <span className="w-3 h-3 rounded" style={{ background: '#1a1240', border: '1px solid #7c3aed' }} />
          Internal node
        </span>
        <span className="flex items-center gap-2">
          <span className="w-6 border-t" style={{ borderColor: '#334155', borderStyle: 'dashed' }} />
          Sibling link
        </span>
        <span>Click a node to inspect. Click child IDs to navigate.</span>
      </div>
    </div>
  )
}
