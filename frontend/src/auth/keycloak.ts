import Keycloak from 'keycloak-js'

const config = {
  url: import.meta.env.VITE_KEYCLOAK_URL,
  realm: import.meta.env.VITE_KEYCLOAK_REALM,
  clientId: import.meta.env.VITE_KEYCLOAK_CLIENT_ID,
}

// keycloak-js does not reject missing settings: it builds "undefined/protocol/..." URLs that
// redirect back to the app, which nests the URL deeper on every hop until the dev server
// answers 431. Fail fast with a readable message instead.
const missingSettings = Object.entries({
  VITE_KEYCLOAK_URL: config.url,
  VITE_KEYCLOAK_REALM: config.realm,
  VITE_KEYCLOAK_CLIENT_ID: config.clientId,
})
  .filter(([, value]) => !value)
  .map(([name]) => name)

const keycloak = new Keycloak(config)

let initializationPromise: Promise<boolean> | undefined

export function initializeKeycloak(): Promise<boolean> {
  if (missingSettings.length > 0) {
    const message =
      `Keycloak is not configured: ${missingSettings.join(', ')} missing. ` +
      'Set them in frontend/.env.development (or .env.local) and restart the dev server.'
    console.error(message)
    return Promise.reject(new Error(message))
  }

  initializationPromise ??= keycloak.init({
    onLoad: 'check-sso',
    pkceMethod: 'S256',
    checkLoginIframe: false,
  })

  return initializationPromise
}

export default keycloak