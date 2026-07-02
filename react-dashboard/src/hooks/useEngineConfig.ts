import { useEffect, useState } from 'react'
import { getConfig, EngineConfig } from '../lib/api'

/**
 * Fetches live engine config from /api/config on mount.
 * All components use this instead of any hardcoded constants.
 */
export function useEngineConfig() {
  const [config,  setConfig]  = useState<EngineConfig | null>(null)
  const [loading, setLoading] = useState(true)
  const [error,   setError]   = useState<string | null>(null)

  useEffect(() => {
    getConfig()
      .then(cfg => { setConfig(cfg); setLoading(false) })
      .catch(e  => { setError(String(e)); setLoading(false) })
  }, [])

  return { config, loading, error }
}
