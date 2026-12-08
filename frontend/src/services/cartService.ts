import { apiRequest } from './api'

import type {
  CartResponse,
  AddCartItemRequest,
  UpdateCartItemRequest,
} from '../types/cart'

export const cartService = {
  getCart(userId: number): Promise<CartResponse> {
    return apiRequest<CartResponse>(
      `/users/${userId}/cart`,
    )
  },

  addItem(
    userId: number,
    request: AddCartItemRequest,
  ): Promise<CartResponse> {
    return apiRequest<CartResponse>(
      `/users/${userId}/cart/items`,
      {
        method: 'POST',
        body: JSON.stringify(request),
      },
    )
  },

  updateItem(
    userId: number,
    productId: number,
    request: UpdateCartItemRequest,
  ): Promise<CartResponse> {
    return apiRequest<CartResponse>(
      `/users/${userId}/cart/items/${productId}`,
      {
        method: 'PUT',
        body: JSON.stringify(request),
      },
    )
  },

  removeItem(
    userId: number,
    productId: number,
  ): Promise<void> {
    return apiRequest<void>(
      `/users/${userId}/cart/items/${productId}`,
      {
        method: 'DELETE',
      },
    )
  },

  clearCart(userId: number): Promise<void> {
    return apiRequest<void>(
      `/users/${userId}/cart/items`,
      {
        method: 'DELETE',
      },
    )
  },
}