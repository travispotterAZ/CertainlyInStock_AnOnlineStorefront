import { BrowserRouter, Routes, Route } from 'react-router-dom'
import AuthProvider from './auth/AuthProvider'
import { useAuth } from './auth/AuthContext'
import Navbar from './components/Navbar'
import Home from './pages/Home'
import Products from './pages/Products'
import Cart from './pages/Cart'
import './App.css'
import Checkout from './pages/Checkout'
import Register from './pages/Register'
import PasswordReset from './pages/PasswordReset'

function Storefront() {
  const { error } = useAuth()

  return (
    <>
      <Navbar />

      {error && (
        <div className="error-banner" role="alert">
          {error}
        </div>
      )}

      <main className="main-content">
        <Routes>
          <Route path="/" element={<Home />} />

          <Route path="/products" element={<Products />} />

          <Route path="/cart" element={<Cart />} />

          <Route path="/checkout" element={<Checkout />} />

          <Route path="/register" element={<Register />} />

          <Route path="/password-reset" element={<PasswordReset />} />
        </Routes>
      </main>

      <footer className="footer">
        CertainlyInStock | SFWE 410
      </footer>
    </>
  )
}

export default function App() {
  return (
    <BrowserRouter>
      <AuthProvider>
        <Storefront />
      </AuthProvider>
    </BrowserRouter>
  )
}