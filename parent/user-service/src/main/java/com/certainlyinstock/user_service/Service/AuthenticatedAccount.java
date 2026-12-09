package com.certainlyinstock.user_service.Service;

import com.certainlyinstock.user_service.Entity.Role;

/**
 * The caller as described by their Keycloak access token: what user-service needs to find
 * their profile, or to create one on first use.
 *
 * @param keycloakId the token's {@code sub} claim
 * @param email      the token's {@code email} claim; may be null if the account has no email
 * @param firstName  the token's {@code given_name} claim; may be null
 * @param lastName   the token's {@code family_name} claim; may be null
 * @param role       ADMIN if the token carries the ADMIN realm role, otherwise CUSTOMER
 */
public record AuthenticatedAccount(
        String keycloakId,
        String email,
        String firstName,
        String lastName,
        Role role) {
}
