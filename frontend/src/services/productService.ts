import { apiRequest } from './api';
import type { Product } from '../types/product';

export const productService = {
    getProducts(): Promise<Product[]> {
        return apiRequest<Product[]>(
            '/certainlyinstock/product-service/products'
        );
    },

    getProductById(productId: number): Promise<Product> {
        return apiRequest<Product>(
            `/certainlyinstock/product-service/products/${productId}`
        );
    },
};