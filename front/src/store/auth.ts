import { create } from 'zustand'
import type { UserInfo } from '@/types'

const TOKEN_KEY = 'easyiot_token'
const USER_KEY = 'easyiot_user'

export function getToken(): string | null {
  try { return localStorage.getItem(TOKEN_KEY) } catch { return null }
}

function loadUser(): UserInfo | null {
  try {
    return JSON.parse(localStorage.getItem(USER_KEY) || 'null') as UserInfo | null
  } catch {
    return null
  }
}

interface AuthState {
  token: string | null
  user: UserInfo | null
  setAuth: (token: string, user: UserInfo) => void
  logout: () => void
}

export const useAuth = create<AuthState>((set) => ({
  token: getToken(),
  user: loadUser(),
  setAuth: (token, user) => {
    try {
      localStorage.setItem(TOKEN_KEY, token)
      localStorage.setItem(USER_KEY, JSON.stringify(user))
    } catch { /* Restricted storage still permits an in-memory session for this tab. */ }
    set({ token, user })
  },
  logout: () => {
    try {
      localStorage.removeItem(TOKEN_KEY)
      localStorage.removeItem(USER_KEY)
    } catch { /* Storage can be unavailable in private or embedded browser contexts. */ }
    set({ token: null, user: null })
  },
}))
