import { useEffect, useState } from 'react';
import { Link } from 'react-router-dom';
import { useAuth } from '../auth/AuthContext';
import { orderService } from '../services/orderService';
import { productService } from '../services/productService';
import type { CheckoutPreviewResponse } from '../types/order';
import type { Product } from '../types/product';
import './Cart.css';
import './Checkout.css';

export default function Checkout() {
    const {
        authenticated,
        loading: authLoading,
        profile,
        profileError,
        login,
    } = useAuth();

    const [preview, setPreview] =
        useState<CheckoutPreviewResponse | null>(null);

    const [products, setProducts] = useState<Product[]>([]);
    const [loading, setLoading] = useState(true);
    const [error, setError] = useState<string | null>(null);

    const userId = profile?.id;

    useEffect(() => {
        if (authLoading || !authenticated || userId === undefined) {
            return;
        }

        let active = true;

        Promise.all([
            orderService.getCheckoutPreview(userId),
            productService.getProducts(),
        ])
            .then(([checkoutData, productData]) => {
                if (active) {
                    setPreview(checkoutData);
                    setProducts(productData);
                    setError(null);
                }
            })
            .catch(() => {
                if (active) {
                    setError('Unable to retrieve your checkout preview.');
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
    }, [authenticated, authLoading, userId]);

    if (authLoading) {
        return <p>Loading...</p>;
    }

    if (!authenticated) {
        return (
            <section className="cart-page">
                <h1>Checkout</h1>
                <p>Please log in to continue.</p>

                <button className="primary-button" onClick={login}>
                    Log In
                </button>
            </section>
        );
    }

    if (!profile) {
        return (
            <section className="cart-page">
                <h1>Checkout</h1>
                <p className="cart-alert" role="alert">
                    {profileError ?? 'Your customer profile is unavailable.'}
                </p>
            </section>
        );
    }

    if (loading) {
        return <p>Loading checkout preview...</p>;
    }

    if (error || !preview || preview.userId !== userId) {
        return (
            <section className="cart-page">
                <h1>Checkout</h1>

                <p className="cart-alert" role="alert">
                    {error ?? 'Checkout information is unavailable.'}
                </p>

                <Link to="/cart" className="primary-button">
                    Return to Cart
                </Link>
            </section>
        );
    }

    if (preview.items.length === 0) {
        return (
            <section className="cart-page">
                <div className="empty-cart">
                    <h2>Your cart is empty</h2>
                    <p>Add products before proceeding to checkout.</p>

                    <Link to="/products" className="primary-button">
                        Browse Products
                    </Link>
                </div>
            </section>
        );
    }

    const totalItems = preview.items.reduce(
        (total, item) => total + item.quantity,
        0,
    );

    const hasMissingProducts = preview.items.some(
        (item) => !products.some(
            (product) => product.pid === item.productId,
        ),
    );

    const subtotal = preview.items.reduce((total, item) => {
        const product = products.find(
            (product) => product.pid === item.productId,
        );

        return total + (
            product
                ? Math.round(product.price * 100) * item.quantity
                : 0
        );
    }, 0) / 100;

    return (
        <section className="cart-page">
            <div className="cart-header">
                <h1>Checkout Preview</h1>
                <p>Review your order before completing checkout.</p>
            </div>

            <div className="cart-layout">
                <div className="checkout-details">
                    <section className="checkout-panel">
                        <h2>Customer Information</h2>

                        <div className="checkout-customer">
                            <div>
                                <span>Customer name</span>
                                <strong>
                                    {profile.firstName} {profile.lastName}
                                </strong>
                            </div>

                            <div>
                                <span>Email address</span>
                                <strong>{profile.email}</strong>
                            </div>
                        </div>
                    </section>

                    <section className="checkout-panel">
                        <h2>Order Items</h2>

                        {preview.items.map((item) => {
                            const product = products.find(
                                (product) =>
                                    product.pid === item.productId,
                            );

                            return (
                                <article
                                    className="checkout-item"
                                    key={item.productId}
                                >
                                    {product && (
                                        <img
                                            src={product.image}
                                            alt={product.category}
                                            className="checkout-item-image"
                                        />
                                    )}

                                    <div className="checkout-item-info">
                                        <h3>
                                            {product?.category ??
                                                `Product #${item.productId}`}
                                        </h3>

                                        <p>Quantity: {item.quantity}</p>
                                    </div>

                                    <strong>
                                        {product
                                            ? `$${(
                                                Math.round(product.price * 100)
                                                * item.quantity / 100
                                            ).toFixed(2)}`
                                            : 'Unavailable'}
                                    </strong>
                                </article>
                            );
                        })}

                        <Link
                            to="/cart"
                            className="checkout-back-link"
                        >
                            Return to Cart
                        </Link>
                    </section>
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

                    <div className="checkout-notice" role="status">
                        <strong>Checkout Preview</strong>
                        <p>
                            Your checkout information has been retrieved
                            successfully. No payment has been processed.
                        </p>
                    </div>
                </aside>
            </div>
        </section>
    );
}