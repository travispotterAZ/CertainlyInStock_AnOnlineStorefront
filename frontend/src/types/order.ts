import type { CartItem } from './cart';

export interface CheckoutPreviewResponse {
    userId: number;
    itemCount: number;
    items: CartItem[];
}