import { Link } from 'react-router-dom'

export default function Home() {
  return (
    <section className="hero">
      <span className="hero-label">
        YOUR ONLINE STOREFRONT
      </span>

      <h1>Welcome to CertainlyInStock</h1>

      <p>
        Discover products, manage your shopping cart,
        and enjoy a simple online shopping experience.
      </p>

      <Link to="/products" className="primary-button">
        Browse Products
      </Link>
    </section>
  )
}