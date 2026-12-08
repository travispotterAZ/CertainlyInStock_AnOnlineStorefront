export interface MeResponse {
  keycloakId: string
  email: string
  firstName: string
  lastName: string
  roles: string[]
}

export interface RegisterRequest {
  email: string
  password: string
  firstName: string
  lastName: string
}

export interface RegisterResponse {
  keycloakId: string
  email: string
}

export interface PasswordResetRequest {
  email: string
}