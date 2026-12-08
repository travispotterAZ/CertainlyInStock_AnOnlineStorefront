import { createContext, useContext } from 'react'
import type { MeResponse } from '../types/auth'
import type { UserProfile } from '../types/user'

export interface AuthContextType {
  authenticated: boolean
  loading: boolean
  user: MeResponse | null
  profile: UserProfile | null
  profileError: string | null
  error: string | null
  login: () => Promise<void>
  logout: () => Promise<void>
}

export const AuthContext = createContext<AuthContextType | undefined>(
  undefined,
)

export function useAuth(): AuthContextType {
  const context = useContext(AuthContext)

  if (!context) {
    throw new Error('useAuth must be used within AuthProvider.')
  }

  return context
}