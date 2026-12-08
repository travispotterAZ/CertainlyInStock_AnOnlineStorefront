import { useEffect, useState } from 'react';
import { Link } from 'react-router-dom';
import { useAuth } from '../auth/AuthContext';
import { cartService } from '../services/cartService';
import { productService } from '../services/productService';
import type { CartResponse } from '../types/cart';
import type { Product } from '../types/product';
import './Cart.css';
import { useNavigate } from 'react-router-dom';

export default function Cart() {
    const {
        authenticated,
        loading: authLoading,
        profile,
        profileError,
        login,
    } = useAuth();

    const [cart, setCart] = useState<CartResponse | null>(null);
    const [products, setProducts] = useState<Product[]>([]);
    const [loading, setLoading] = useState(true);
    const [updating, setUpdating] = useState(false);
    const [error, setError] = useState<string | null>(null);
    const navigate = useNavigate();

    const userId = profile?.id;

    useEffect(() => {
        if (authLoading || !authenticated || userId === undefined) {
            return;
        }

        let active = true;

        async function loadCart() {
            try {
                const [cartData, productData] = await Promise.all([
                    cartService.getCart(userId!),
                    productService.getProducts(),
                ]);

                if (active) {
                    setCart(cartData);
                    setProducts(productData);
                    setError(null);
                }
            } catch {
                if (active) {
                    setError('Unable to retrieve your shopping cart.');
                }
            } finally {
                if (active) {
                    setLoading(false);
                }
            }
        }

        void loadCart();

        return () => {
            active = false;
        };
    }, [authenticated, authLoading, userId]);

    async function handleUpdateQuantity(
        productId: number,
        quantity: number,
    ) {
        if (userId === undefined || quantity < 1 || updating) {
            return;
        }

        setUpdating(true);
        setError(null);

        try {
            await cartService.updateItem(userId, productId, {
                quantity,
            });

            setCart(await cartService.getCart(userId));
        } catch {
            setError('Unable to update the item quantity.');
        } finally {
            setUpdating(false);
        }
    }

    async function handleRemoveItem(productId: number) {
        if (userId === undefined || updating) {
            return;
        }

        setUpdating(true);
        setError(null);

        try {
            await cartService.removeItem(userId, productId);
            setCart(await cartService.getCart(userId));
        } catch {
            setError('Unable to remove the item from your cart.');
        } finally {
            setUpdating(false);
        }
    }

    async function handleClearCart() {
        if (userId === undefined || updating) {
            return;
        }

        if (!window.confirm('Are you sure you want to clear your cart?')) {
            return;
        }

        setUpdating(true);
        setError(null);

        try {
            await cartService.clearCart(userId);
            setCart(await cartService.getCart(userId));
        } catch {
            setError('Unable to clear your shopping cart.');
        } finally {
            setUpdating(false);
        }
    }

    if (authLoading) {
        return <p>Loading...</p>;
    }

    if (!authenticated) {
        return (
            <section className="cart-page">
                <h1>Shopping Cart</h1>
                <p>Please log in to access your shopping cart.</p>

                <button className="primary-button" onClick={login}>
                    Log In
                </button>
            </section>
        );
    }

    if (!profile) {
        return (
            <section className="cart-page">
                <h1>Shopping Cart</h1>
                <p className="cart-alert" role="alert">
                    {profileError ?? 'Your customer profile is unavailable.'}
                </p>
            </section>
        );
    }

    if (loading) {
        return <p>Loading your shopping cart...</p>;
    }

    if (!cart || cart.userId !== userId) {
        return (
            <section className="cart-page">
                <h1>Shopping Cart</h1>
                <p className="cart-alert" role="alert">
                    {error ?? 'Unable to retrieve your cart.'}
                </p>
            </section>
        );
    }

    const totalItems = cart.items.reduce(
        (total, item) => total + item.quantity,
        0,
    );

    const subtotal = cart.items.reduce((total, item) => {
        const product = products.find(
            (product) => product.pid === item.productId,
        );

        return total + (
            product
                ? Math.round(product.price * 100) * item.quantity
                : 0
        );
    }, 0) / 100;

    const hasMissingProducts = cart.items.some(
        (item) => !products.some(
            (product) => product.pid === item.productId,
        ),
    );

    return (
        <section className="cart-page">
            <div className="cart-header">
                <h1>Shopping Cart</h1>
                <p>Review and manage your selected products.</p>
            </div>

            {error && (
                <div className="cart-alert" role="alert">
                    {error}
                </div>
            )}

            {cart.items.length === 0 ? (
                <div className="empty-cart">
                    <h2>Your cart is empty</h2>
                    <p>Explore our products and find something you like.</p>

                    <Link to="/products" className="primary-button">
                        Browse Products
                    </Link>
                </div>
            ) : (
                <div className="cart-layout">
                    <div className="cart-items-panel">
                        {cart.items.map((item) => {
                            const product = products.find(
                                (product) =>
                                    product.pid === item.productId,
                            );

                            return (
                                <article
                                    className="cart-item"
                                    key={item.productId}
                                >
                                    {product && (
                                        <img
                                            className="cart-item-image"
                                            src={product.image}
                                            alt={product.category}
                                        />
                                    )}

                                    <div className="cart-item-information">
                                        <h2>
                                            {product?.category ??
                                                `Product #${item.productId}`}
                                        </h2>

                                        <p className="cart-unit-price">
                                            {product
                                                ? `$${product.price.toFixed(2)} each`
                                                : 'Price unavailable'}
                                        </p>

                                        <div className="quantity-controls">
                                            <button
                                                disabled={
                                                    updating ||
                                                    item.quantity <= 1
                                                }
                                                aria-label="Decrease quantity"
                                                onClick={() =>
                                                    void handleUpdateQuantity(
                                                        item.productId,
                                                        item.quantity - 1,
                                                    )
                                                }
                                            >
                                                −
                                            </button>

                                            <span>{item.quantity}</span>

                                            <button
                                                disabled={updating}
                                                aria-label="Increase quantity"
                                                onClick={() =>
                                                    void handleUpdateQuantity(
                                                        item.productId,
                                                        item.quantity + 1,
                                                    )
                                                }
                                            >
                                                +
                                            </button>
                                        </div>

                                        <button
                                            className="remove-item-button"
                                            disabled={updating}
                                            onClick={() =>
                                                void handleRemoveItem(
                                                    item.productId,
                                                )
                                            }
                                        >
                                            Remove
                                        </button>
                                    </div>

                                    <div className="cart-item-total">
                                        {product
                                            ? `$${(
                                                Math.round(product.price * 100)
                                                * item.quantity / 100
                                            ).toFixed(2)}`
                                            : 'Unavailable'}
                                    </div>
                                </article>
                            );
                        })}

                        <div className="cart-actions">
                            <Link to="/products">
                                Continue Shopping
                            </Link>

                            <button
                                className="clear-cart-button"
                                disabled={updating}
                                onClick={() => void handleClearCart()}
                            >
                                Clear Cart
                            </button>
                        </div>
                    </div>

                    <aside className="order-summary">
                        <h2>Order Summary</h2>

                        <div className="summary-row">
                            <span>Total items</span>
                            <strong>{totalItems}</strong>
                        </div>

                        <div className="summary-row">
                            <span>Subtotal</span>
                            <strong>
                                {hasMissingProducts
                                    ? 'Unavailable'
                                    : `$${subtotal.toFixed(2)}`}
                            </strong>
                        </div>

                        <div className="summary-total">
                            <span>Estimated total</span>
                            <strong>
                                {hasMissingProducts
                                    ? 'Unavailable'
                                    : `$${subtotal.toFixed(2)}`}
                            </strong>
                        </div>

                        <p className="summary-note">
                            Taxes and shipping are not included.
                        </p>

                        {hasMissingProducts && (
                            <p className="cart-alert" role="alert">
                                Some products are unavailable.
                                Remove them before proceeding.
                            </p>
                        )}

                        <button
                            className="checkout-button"
                            disabled={updating || hasMissingProducts}
                            onClick={() => navigate('/checkout')}
                        >
                            Proceed to Checkout
                        </button>
                    </aside>
                </div>
            )}
        </section>
    );
}