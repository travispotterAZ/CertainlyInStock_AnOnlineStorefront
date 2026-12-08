import { Link } from 'react-router-dom'
import { useAuth } from '../auth/AuthContext'

export default function Navbar() {
  const { authenticated, loading, user, login, logout } = useAuth()

  return (
    <header className="navbar">
      <Link to="/" className="brand">
        CertainlyInStock
      </Link>

      <nav className="nav-links">
        <Link to="/">Home</Link>
        <Link to="/products">Products</Link>

        {authenticated && (
          <Link to="/cart">Cart</Link>
        )}
      </nav>

      <div className="nav-account">
        {loading ? (
          <span>Loading...</span>
        ) : authenticated ? (
          <>
            <span>
              Welcome, {user?.firstName || 'Customer'}
            </span>

            <button onClick={() => void logout()}>
              Log Out
            </button>
          </>
        ) : (
          <>
            <Link to="/password-reset" className="nav-account-link">
              Forgot Password?
            </Link>

            <Link to="/register" className="nav-account-link">
              Register
            </Link>

            <button onClick={() => void login()}>
              Log In
            </button>
          </>
        )}
      </div>
    </header>
  )
}