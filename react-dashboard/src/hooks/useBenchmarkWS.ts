import { useEffect, useRef, useState, useCallback } from 'react'
import { Client, IMessage } from '@stomp/stompjs'
import SockJS from 'sockjs-client'

export interface BenchmarkMetric {
  phase:            string
  opsCompleted:     number
  totalOps:         number
  progressPct:      number
  avgInsertMs:      number
  avgSearchMs:      number
  searchTargetMs:   number   // live from engine config, not hardcoded
  hitRate:          number
  hitCount:         number
  missCount:        number
  walBytes:         number
  poolSize:         number
  poolCapacity:     number   // live from engine config
  evictionCount:    number
  timestampMs:      number
}

interface UseBenchmarkWSReturn {
  metrics:    BenchmarkMetric[]
  latest:     BenchmarkMetric | null
  connected:  boolean
  connect:    () => void
  disconnect: () => void
  clearData:  () => void
}

// Max data points kept in memory — read from query param or default 300
const MAX_POINTS = (() => {
  const p = new URLSearchParams(window.location.search).get('maxPoints')
  return p ? parseInt(p, 10) : 300
})()

export function useBenchmarkWS(wsUrl?: string): UseBenchmarkWSReturn {
  // wsUrl defaults to same host as page (works dev + prod)
  // Connect directly to backend port to avoid nginx SockJS proxy issues
  const backendHost = window.location.hostname
  const resolvedUrl = wsUrl ?? `${window.location.protocol}//${backendHost}:8090/ws`

  const [metrics,   setMetrics]   = useState<BenchmarkMetric[]>([])
  const [connected, setConnected] = useState(false)
  const clientRef = useRef<Client | null>(null)

  const connect = useCallback(() => {
    if (clientRef.current?.connected) return

    const client = new Client({
      webSocketFactory: () => new SockJS(resolvedUrl),
      reconnectDelay: 3000,
      onConnect: () => {
        setConnected(true)
        client.subscribe('/topic/benchmark', (msg: IMessage) => {
          try {
            const data: BenchmarkMetric = JSON.parse(msg.body)
            setMetrics(prev => {
              const next = [...prev, data]
              return next.length > MAX_POINTS ? next.slice(-MAX_POINTS) : next
            })
          } catch { /* ignore */ }
        })
      },
      onDisconnect: () => setConnected(false),
      onStompError: () => setConnected(false),
    })

    client.activate()
    clientRef.current = client
  }, [resolvedUrl])

  const disconnect = useCallback(() => {
    clientRef.current?.deactivate()
    setConnected(false)
  }, [])

  const clearData = useCallback(() => setMetrics([]), [])

  useEffect(() => {
    connect()
    return () => { clientRef.current?.deactivate() }
  }, [connect])

  const latest = metrics.length > 0 ? metrics[metrics.length - 1] : null
  return { metrics, latest, connected, connect, disconnect, clearData }
}
