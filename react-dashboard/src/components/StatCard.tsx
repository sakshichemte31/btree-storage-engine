interface StatCardProps {
  label:     string
  value:     string | number
  unit?:     string
  color?:    string
  subtitle?: string
  trend?:    'up' | 'down' | 'neutral'
  icon?:     React.ReactNode
}

export function StatCard({ label, value, unit, color = 'var(--accent)', subtitle, trend, icon }: StatCardProps) {
  return (
    <div style={{
      background: 'var(--bg-card)',
      border: '1px solid var(--border)',
      borderRadius: 12,
      padding: '16px 18px',
      display: 'flex',
      flexDirection: 'column',
      gap: 6,
      transition: 'border-color 0.2s, box-shadow 0.2s',
      position: 'relative',
      overflow: 'hidden',
    }}
    onMouseEnter={e => {
      (e.currentTarget as HTMLElement).style.borderColor = 'var(--border-bright)'
      ;(e.currentTarget as HTMLElement).style.boxShadow = `0 0 20px rgba(0,212,255,0.06)`
    }}
    onMouseLeave={e => {
      (e.currentTarget as HTMLElement).style.borderColor = 'var(--border)'
      ;(e.currentTarget as HTMLElement).style.boxShadow = 'none'
    }}>
      {/* Subtle accent line at top */}
      <div style={{ position: 'absolute', top: 0, left: 0, right: 0, height: 2, background: color, opacity: 0.4 }} />

      <div style={{ display: 'flex', alignItems: 'center', justifyContent: 'space-between' }}>
        <span className="section-label">{label}</span>
        {icon && <span style={{ color: 'var(--text-dim)', opacity: 0.6 }}>{icon}</span>}
      </div>

      <div style={{ display: 'flex', alignItems: 'baseline', gap: 4 }}>
        <span style={{ fontSize: 28, fontWeight: 700, color, lineHeight: 1, fontFamily: 'JetBrains Mono, monospace' }}>
          {value}
        </span>
        {unit && (
          <span style={{ fontSize: 12, color: 'var(--text-muted)', marginLeft: 2 }}>{unit}</span>
        )}
        {trend && (
          <span style={{ fontSize: 12, marginLeft: 4, color: trend === 'up' ? 'var(--success)' : trend === 'down' ? 'var(--danger)' : 'var(--text-muted)' }}>
            {trend === 'up' ? '↑' : trend === 'down' ? '↓' : '—'}
          </span>
        )}
      </div>

      {subtitle && (
        <span style={{ fontSize: 11, color: 'var(--text-muted)', fontFamily: 'JetBrains Mono, monospace' }}>
          {subtitle}
        </span>
      )}
    </div>
  )
}

/* Compact ring gauge for % metrics */
export function GaugeCard({ label, pct, color = 'var(--accent)', center }: { label: string; pct: number; color?: string; center?: string }) {
  const r = 30
  const circ = 2 * Math.PI * r
  const offset = circ * (1 - pct / 100)

  return (
    <div style={{
      background: 'var(--bg-card)',
      border: '1px solid var(--border)',
      borderRadius: 12,
      padding: '16px 18px',
      display: 'flex',
      flexDirection: 'column',
      alignItems: 'center',
      gap: 8,
    }}>
      <svg width={80} height={80} viewBox="-40 -40 80 80">
        <circle r={r} cx={0} cy={0} className="ring-track" strokeWidth={6} />
        <circle r={r} cx={0} cy={0} className="ring-fill"
          stroke={color}
          strokeWidth={6}
          strokeDasharray={circ}
          strokeDashoffset={offset}
          transform="rotate(-90)"
        />
        <text textAnchor="middle" dominantBaseline="central"
          style={{ fontSize: 14, fontWeight: 700, fill: color, fontFamily: 'JetBrains Mono, monospace' }}>
          {center ?? `${pct.toFixed(0)}%`}
        </text>
      </svg>
      <span className="section-label">{label}</span>
    </div>
  )
}
