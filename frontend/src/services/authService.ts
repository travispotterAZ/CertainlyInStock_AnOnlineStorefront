import { apiRequest } from './api'

import type {
  MeResponse,
  RegisterRequest,
  RegisterResponse,
  PasswordResetRequest,
} from '../types/auth'

export const authService = {
  getCurrentUser(): Promise<MeResponse> {
    return apiRequest<MeResponse>('/auth/me')
  },

  register(
    request: RegisterRequest,
  ): Promise<RegisterResponse> {
    return apiRequest<RegisterResponse>(
      '/auth/register',
      {
        method: 'POST',
        body: JSON.stringify(request),
      },
      false,
    )
  },

  requestPasswordReset(
    request: PasswordResetRequest,
  ): Promise<void> {
    return apiRequest<void>(
      '/auth/password-reset',
      {
        method: 'POST',
        body: JSON.stringify(request),
      },
      false,
    )
  },
}