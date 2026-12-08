import { useState } from 'react';
import type { FormEvent } from 'react';
import { Link } from 'react-router-dom';
import { useAuth } from '../auth/AuthContext';
import { authService } from '../services/authService';
import './Account.css';

export default function Register() {
    const { authenticated, loading, login } = useAuth();

    const [firstName, setFirstName] = useState('');
    const [lastName, setLastName] = useState('');
    const [email, setEmail] = useState('');
    const [password, setPassword] = useState('');
    const [confirmPassword, setConfirmPassword] = useState('');

    const [submitting, setSubmitting] = useState(false);
    const [success, setSuccess] = useState(false);
    const [error, setError] = useState<string | null>(null);

    async function handleSubmit(event: FormEvent<HTMLFormElement>) {
        event.preventDefault();

        if (submitting) return;

        setError(null);

        if (password !== confirmPassword) {
            setError('Passwords do not match.');
            return;
        }

        setSubmitting(true);

        try {
            await authService.register({
                firstName: firstName.trim(),
                lastName: lastName.trim(),
                email: email.trim(),
                password,
            });

            setSuccess(true);
            setPassword('');
            setConfirmPassword('');
        } catch {
            setError(
                'Unable to create your account. Please verify your information and try again.',
            );
        } finally {
            setSubmitting(false);
        }
    }

    if (loading) {
        return <p>Loading...</p>;
    }

    if (authenticated) {
        return (
            <section className="account-page">
                <div className="account-panel">
                    <h1>You are already logged in</h1>

                    <Link to="/products" className="primary-button">
                        Browse Products
                    </Link>
                </div>
            </section>
        );
    }

    return (
        <section className="account-page">
            <div className="account-panel">
                <h1>Create an Account</h1>

                <p className="account-description">
                    Join CertainlyInStock and start shopping today.
                </p>

                {success ? (
                    <>
                        <div className="account-success" role="status">
                            Your account has been created successfully.
                            You can now log in.
                        </div>

                        <button
                            className="account-submit-button"
                            onClick={() => void login()}
                        >
                            Log In
                        </button>
                    </>
                ) : (
                    <form
                        className="account-form"
                        onSubmit={handleSubmit}
                    >
                        {error && (
                            <div className="account-error" role="alert">
                                {error}
                            </div>
                        )}

                        <div className="account-name-row">
                            <label>
                                First name
                                <input
                                    type="text"
                                    autoComplete="given-name"
                                    value={firstName}
                                    onChange={(event) =>
                                        setFirstName(event.target.value)
                                    }
                                    required
                                />
                            </label>

                            <label>
                                Last name
                                <input
                                    type="text"
                                    autoComplete="family-name"
                                    value={lastName}
                                    onChange={(event) =>
                                        setLastName(event.target.value)
                                    }
                                    required
                                />
                            </label>
                        </div>

                        <label>
                            Email address
                            <input
                                type="email"
                                autoComplete="email"
                                value={email}
                                onChange={(event) =>
                                    setEmail(event.target.value)
                                }
                                required
                            />
                        </label>

                        <label>
                            Password
                            <input
                                type="password"
                                autoComplete="new-password"
                                value={password}
                                onChange={(event) =>
                                    setPassword(event.target.value)
                                }
                                minLength={8}
                                required
                            />
                        </label>

                        <label>
                            Confirm password
                            <input
                                type="password"
                                autoComplete="new-password"
                                value={confirmPassword}
                                onChange={(event) =>
                                    setConfirmPassword(event.target.value)
                                }
                                minLength={8}
                                required
                            />
                        </label>

                        <button
                            type="submit"
                            className="account-submit-button"
                            disabled={submitting}
                        >
                            {submitting
                                ? 'Creating Account...'
                                : 'Create Account'}
                        </button>

                        <p className="account-footer">
                            Already have an account?{' '}
                            <button
                                type="button"
                                className="account-text-button"
                                onClick={() => void login()}
                            >
                                Log In
                            </button>
                        </p>
                    </form>
                )}
            </div>
        </section>
    );
}