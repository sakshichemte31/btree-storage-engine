const BASE = '/api'

export async function executeQuery(sql: string) {
  const res = await fetch(`${BASE}/query`, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ sql }),
  })
  return res.json()
}

export async function explainQuery(sql: string) {
  const res = await fetch(`${BASE}/explain?sql=${encodeURIComponent(sql)}`)
  return res.json()
}

export async function getStats() {
  const res = await fetch(`${BASE}/stats`)
  return res.json()
}

export async function getConfig(): Promise<EngineConfig> {
  const res = await fetch(`${BASE}/config`)
  return res.json()
}

export async function startBenchmark(type = 'full', count?: number) {
  const params = new URLSearchParams({ type })
  if (count != null) params.set('count', String(count))
  const res = await fetch(`${BASE}/benchmark/start?${params}`, { method: 'POST' })
  return res.json()
}

export async function getWalStats() {
  const res = await fetch(`${BASE}/wal/stats`)
  return res.json()
}

export async function triggerCheckpoint() {
  const res = await fetch(`${BASE}/wal/checkpoint`, { method: 'POST' })
  return res.json()
}

export async function getBloomStats() {
  const res = await fetch(`${BASE}/bloom/stats`)
  return res.json()
}

export async function checkBloomKey(key: number) {
  const res = await fetch(`${BASE}/bloom/check?key=${key}`)
  return res.json()
}

export async function resetBloom() {
  const res = await fetch(`${BASE}/bloom/reset`, { method: 'POST' })
  return res.json()
}

export async function getTxnStats() {
  const res = await fetch(`${BASE}/txn/stats`)
  return res.json()
}

export async function beginTxn() {
  const res = await fetch(`${BASE}/txn/begin`, { method: 'POST' })
  return res.json()
}

export async function commitTxn(txnId: number) {
  const res = await fetch(`${BASE}/txn/${txnId}/commit`, { method: 'POST' })
  return res.json()
}

export async function rollbackTxn(txnId: number) {
  const res = await fetch(`${BASE}/txn/${txnId}/rollback`, { method: 'POST' })
  return res.json()
}

export async function batchTxn(ops: Array<{ op: string; key: number; value?: string }>) {
  const res = await fetch(`${BASE}/txn/batch`, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify(ops),
  })
  return res.json()
}

export async function getTreeStats() {
  const res = await fetch(`${BASE}/tree/stats`)
  return res.json()
}

export async function getTreeVisualize(maxNodes = 200) {
  const res = await fetch(`${BASE}/tree/visualize?maxNodes=${maxNodes}`)
  return res.json()
}

export interface EngineConfig {
  pageSize:                number
  bufferPoolCapacity:      number
  treeOrder:               number
  treeMinKeys:             number
  benchmarkTotalOps:       number
  benchmarkReportInterval: number
  searchTargetMs:          number
  serverPort:              number
}

// ── WAL Replay ────────────────────────────────────────────────────
export async function getWalReplay(limit = 500, offset = 0) {
  const res = await fetch(`${BASE}/wal/replay?limit=${limit}&offset=${offset}`)
  return res.json()
}

export async function getWalReplaySummary() {
  const res = await fetch(`${BASE}/wal/replay/summary`)
  return res.json()
}

export async function getWalReplayTxn(txnId: number) {
  const res = await fetch(`${BASE}/wal/replay/txn/${txnId}`)
  return res.json()
}

// ── Buffer Pool Heatmap ───────────────────────────────────────────
export async function getBufferHeatmap() {
  const res = await fetch(`${BASE}/buffer/heatmap`)
  return res.json()
}

export async function getBufferLiveStats() {
  const res = await fetch(`${BASE}/buffer/stats/live`)
  return res.json()
}

// ── Chaos Mode ────────────────────────────────────────────────────
export async function injectChaos(seedKeys = 500, verifyKeys = 100) {
  const res = await fetch(
    `${BASE}/chaos/inject?seedKeys=${seedKeys}&verifyKeys=${verifyKeys}`,
    { method: 'POST' }
  )
  return res.json()
}

export async function getChaosStatus() {
  const res = await fetch(`${BASE}/chaos/status`)
  return res.json()
}

export async function seedChaosData(count = 200) {
  const res = await fetch(`${BASE}/chaos/seed?count=${count}`, { method: 'POST' })
  return res.json()
}
