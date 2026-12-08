import { apiRequest } from './api';
import type { CheckoutPreviewResponse } from '../types/order';

export const orderService = {
    getCheckoutPreview(
        userId: number,
    ): Promise<CheckoutPreviewResponse> {
        return apiRequest<CheckoutPreviewResponse>(
            `/api/payments/checkout-preview/${userId}`,
        );
    },
};