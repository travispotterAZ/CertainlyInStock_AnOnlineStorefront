import type { Product } from '../types/product';

interface ProductCardProps {
    product: Product;
    onAddToCart: (productId: number) => Promise<void>;
    adding: boolean;
    disabled: boolean;
}

export default function ProductCard({
    product,
    onAddToCart,
    adding,
    disabled,
}: ProductCardProps) {
    return (
        <article className="product-card">
            <div className="product-image-container">
                <img
                    src={product.image}
                    alt={product.category}
                    className="product-image"
                    loading="lazy"
                />
            </div>

            <div className="product-information">
                <h2>{product.category}</h2>

                <p className="product-price">
                    ${product.price.toFixed(2)}
                </p>

                <button
                    className="add-to-cart-button"
                    disabled={disabled || adding || !product.status}
                    onClick={() => void onAddToCart(product.pid)}
                >
                    {!product.status
                        ? 'Unavailable'
                        : adding
                            ? 'Adding...'
                            : 'Add to Cart'}
                </button>
            </div>
        </article>
    );
}