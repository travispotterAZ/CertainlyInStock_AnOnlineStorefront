import { useEffect, useState } from 'react';
import { Link } from 'react-router-dom';
import { useAuth } from '../auth/AuthContext';
import { productService } from '../services/productService';
import { cartService } from '../services/cartService';
import type { Product } from '../types/product';
import ProductCard from '../components/ProductCard';
import './Products.css';

export default function Products() {
    const {
        authenticated,
        loading: authLoading,
        profile,
        profileError,
        login,
    } = useAuth();

    const [products, setProducts] = useState<Product[]>([]);
    const [loading, setLoading] = useState(true);
    const [error, setError] = useState<string | null>(null);

    const [addingProductId, setAddingProductId] =
        useState<number | null>(null);

    const [cartMessage, setCartMessage] =
        useState<string | null>(null);

    const [cartError, setCartError] =
        useState<string | null>(null);

    useEffect(() => {
        if (authLoading || !authenticated) {
            return;
        }

        let active = true;

        productService.getProducts()
            .then((data) => {
                if (active) {
                    setProducts(data);
                    setError(null);
                }
            })
            .catch(() => {
                if (active) {
                    setError(
                        'Unable to retrieve products. Please try again later.',
                    );
                }
            })
            .finally(() => {
                if (active) {
                    setLoading(false);
                }
            });

        return () => {
            active = false;
        };
    }, [authenticated, authLoading]);

    async function handleAddToCart(productId: number) {
        if (!profile || addingProductId !== null) {
            return;
        }

        const product = products.find(
            (item) => item.pid === productId,
        );

        if (!product || !product.status) {
            setCartMessage(null);
            setCartError('This product is currently unavailable.');
            return;
        }

        setAddingProductId(productId);
        setCartMessage(null);
        setCartError(null);

        try {
            await cartService.addItem(profile.id, {
                productId,
                quantity: 1,
            });

            setCartMessage(
                `${product.category} added to your cart.`,
            );
        } catch {
            setCartError(
                'Unable to add the product to your cart. Please try again.',
            );
        } finally {
            setAddingProductId(null);
        }
    }

    if (authLoading) {
        return <p>Loading...</p>;
    }

    if (!authenticated) {
        return (
            <section className="products-page">
                <h1>Product Catalog</h1>
                <p>Please log in to browse our products.</p>

                <button
                    className="catalog-login-button"
                    onClick={login}
                >
                    Log In
                </button>
            </section>
        );
    }

    if (loading) {
        return <p>Loading products...</p>;
    }

    if (error) {
        return <p role="alert">{error}</p>;
    }

    return (
        <section className="products-page">
            <div className="products-header">
                <h1>Product Catalog</h1>
                <p>
                    Explore our collection of clothing and footwear.
                </p>
            </div>

            {profileError && (
                <div className="cart-error-message" role="alert">
                    {profileError} Shopping cart functionality is unavailable.
                </div>
            )}

            {cartMessage && (
                <div className="cart-success-message" role="status">
                    <span>{cartMessage}</span>

                    <Link to="/cart">
                        View Cart
                    </Link>
                </div>
            )}

            {cartError && (
                <div className="cart-error-message" role="alert">
                    {cartError}
                </div>
            )}

            <p className="product-count">
                {products.length} products
            </p>

            {products.length === 0 ? (
                <p>No products are currently available.</p>
            ) : (
                <div className="product-grid">
                    {products.map((product) => (
                        <ProductCard
                            key={product.pid}
                            product={product}
                            onAddToCart={handleAddToCart}
                            adding={addingProductId === product.pid}
                            disabled={
                                !profile || addingProductId !== null
                            }
                        />
                    ))}
                </div>
            )}
        </section>
    );
}