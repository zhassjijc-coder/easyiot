import { createContext, useCallback, useContext, useEffect, useState, type ReactNode } from 'react'
import { get } from '@/api/http'
import { useAuth } from './auth'

const Features = createContext({ video: false, loading: true, error: '', reload: () => {} })

export function FeatureProvider({ children }: { children: ReactNode }) {
  const token = useAuth(s => s.token)
  const [revision, setRevision] = useState(0)
  const [result, setResult] = useState<{ token: string | null; video: boolean; error: string }>()
  const reload = useCallback(() => { setResult(undefined); setRevision(n => n + 1) }, [])
  useEffect(() => {
    let active = true
    if (token) get<{ video: boolean }>('/features').then(data => {
      if (active) setResult({ token, video: data.video === true, error: '' })
    }).catch(() => { if (active) setResult({ token, video: false, error: '无法读取模块配置，请重试' }) })
    return () => { active = false }
  }, [token, revision])
  const current = result?.token === token ? result : undefined
  return <Features.Provider value={{ video: current?.video ?? false, loading: !current, error: current?.error ?? '', reload }}>{children}</Features.Provider>
}

export const useFeatures = () => useContext(Features)
