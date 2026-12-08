import { useState } from 'react';
import type { FormEvent } from 'react';
import { useAuth } from '../auth/AuthContext';
import { authService } from '../services/authService';
import './Account.css';

export default function PasswordReset() {
    const { login } = useAuth();

    const [email, setEmail] = useState('');
    const [submitting, setSubmitting] = useState(false);
    const [success, setSuccess] = useState(false);
    const [error, setError] = useState<string | null>(null);

    async function handleSubmit(event: FormEvent<HTMLFormElement>) {
        event.preventDefault();

        if (submitting) return;

        setSubmitting(true);
        setError(null);

        try {
            await authService.requestPasswordReset({
                email: email.trim(),
            });

            setSuccess(true);
        } catch {
            setError(
                'Unable to submit your password reset request. Please try again later.',
            );
        } finally {
            setSubmitting(false);
        }
    }

    return (
        <section className="account-page">
            <div className="account-panel">
                <h1>Reset Your Password</h1>

                <p className="account-description">
                    Enter the email address associated with your account
                    to request password reset instructions.
                </p>

                {success ? (
                    <>
                        <div className="account-success" role="status">
                            If an account exists with this email address,
                            password reset instructions will be sent to you.
                        </div>

                        <button
                            className="account-submit-button"
                            onClick={() => void login()}
                        >
                            Return to Login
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

                        <button
                            type="submit"
                            className="account-submit-button"
                            disabled={submitting}
                        >
                            {submitting
                                ? 'Submitting Request...'
                                : 'Send Reset Instructions'}
                        </button>

                        <p className="account-footer">
                            Remember your password?{' '}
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