import { apiRequest } from './api'
import type { UserProfile } from '../types/user'

export const userService = {
  getCurrentUser(): Promise<UserProfile> {
    return apiRequest<UserProfile>(
      '/certainlyinstock/users/me',
    )
  },
}