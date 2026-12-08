import { useEffect, useState } from 'react'
import type { ReactNode } from 'react'
import { AuthContext } from './AuthContext'
import keycloak, { initializeKeycloak } from './keycloak'
import { authService } from '../services/authService'
import { userService } from '../services/userService'
import type { MeResponse } from '../types/auth'
import type { UserProfile } from '../types/user'

interface AuthProviderProps {
  children: ReactNode
}

export default function AuthProvider({
  children,
}: AuthProviderProps) {
  const [authenticated, setAuthenticated] = useState(false)
  const [loading, setLoading] = useState(true)
  const [user, setUser] = useState<MeResponse | null>(null)
  const [profile, setProfile] = useState<UserProfile | null>(null)
  const [profileError, setProfileError] = useState<string | null>(null)
  const [error, setError] = useState<string | null>(null)

  useEffect(() => {
    let active = true

    async function initialize() {
      try {
        const isAuthenticated = await initializeKeycloak()

        if (!active) return

        setAuthenticated(isAuthenticated)

        if (isAuthenticated) {
          const currentUser = await authService.getCurrentUser()

          if (!active) return

          setUser(currentUser)

          try {
            const currentProfile = await userService.getCurrentUser()

            if (active) {
              setProfile(currentProfile)
            }
          } catch {
            if (active) {
              setProfile(null)
              setProfileError(
                'Unable to retrieve your customer profile.',
              )
            }
          }
        }
      } catch {
        if (active) {
          setError('Unable to initialize authentication.')
        }
      } finally {
        if (active) {
          setLoading(false)
        }
      }
    }

    void initialize()

    return () => {
      active = false
    }
  }, [])

  async function login() {
    await keycloak.login({
      redirectUri: window.location.origin,
    })
  }

  async function logout() {
    await keycloak.logout({
      redirectUri: window.location.origin,
    })
  }

  return (
    <AuthContext.Provider
      value={{
        authenticated,
        loading,
        user,
        profile,
        profileError,
        error,
        login,
        logout,
      }}
    >
      {children}
    </AuthContext.Provider>
  )
}