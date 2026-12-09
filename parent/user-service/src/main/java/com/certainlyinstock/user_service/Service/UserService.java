package com.certainlyinstock.user_service.Service;

import java.util.List;

import com.certainlyinstock.user_service.Entity.User;

public interface UserService {

    User createUser(User user);

    User getUserById(Long id);

    User getUserByKeycloakId(String keycloakId);

    /**
     * Returns the caller's profile, creating it from their token on first use. Covers Keycloak
     * accounts that never went through {@code /auth/register}: the realm's seeded test users
     * and accounts made in the Keycloak admin console.
     */
    User getOrCreateCurrentUser(AuthenticatedAccount account);

    List<User> getAllUsers();

    User updateUser(Long id, User user);

    void deleteUser(Long id);
}