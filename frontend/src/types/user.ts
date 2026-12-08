export interface UserProfile {
  id: number
  email: string
  keycloakId: string
  firstName: string
  lastName: string
  role: 'ADMIN' | 'CUSTOMER'
  createdAt: string
  updatedAt: string
}