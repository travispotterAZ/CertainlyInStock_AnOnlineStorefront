import keycloak from '../auth/keycloak'

const API_BASE_URL =
  import.meta.env.VITE_API_BASE_URL || '/backend'

export async function apiRequest<T>(
  path: string,
  options: RequestInit = {},
  requiresAuth = true,
): Promise<T> {
  const headers = new Headers(options.headers)

  if (options.body && !headers.has('Content-Type')) {
    headers.set('Content-Type', 'application/json')
  }

  if (requiresAuth) {
    if (!keycloak.authenticated) {
      throw new Error('Authentication required.')
    }

    await keycloak.updateToken(30)

    if (!keycloak.token) {
      throw new Error('Access token unavailable.')
    }

    headers.set('Authorization', `Bearer ${keycloak.token}`)
  }

  const response = await fetch(`${API_BASE_URL}${path}`, {
    ...options,
    headers,
  })

  if (!response.ok) {
    throw new Error(`API request failed: ${response.status}`)
  }

  const body = await response.text()

  return (body ? JSON.parse(body) : undefined) as T
}