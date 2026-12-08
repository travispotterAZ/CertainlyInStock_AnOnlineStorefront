package com.certainlyinstock.cart_service.service;

import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;
import org.springframework.web.server.ResponseStatusException;

import com.certainlyinstock.cart_service.client.UserClient;
import com.certainlyinstock.cart_service.dto.UserProfileResponse;

@Service
public class CartAuthorizationService {

    private final UserClient userClient;

    public CartAuthorizationService(UserClient userClient) {
        this.userClient = userClient;
    }

    public void verifyCartOwnership(Long userId) {

        Authentication authentication =
                SecurityContextHolder.getContext().getAuthentication();

        if (authentication == null || !authentication.isAuthenticated()) {
            throw new ResponseStatusException(
                    HttpStatus.UNAUTHORIZED,
                    "Authentication required");
        }

        // Administrators retain access to all carts.
        boolean isAdmin = authentication.getAuthorities()
                .stream()
                .anyMatch(authority ->
                        authority.getAuthority().equals("ROLE_ADMIN"));

        if (isAdmin) {
            return;
        }

        UserProfileResponse profile;

        try {
            profile = userClient.getCurrentUser();

        } catch (RestClientResponseException ex) {

            int status = ex.getStatusCode().value();

            if (status == 401 || status == 403 || status == 404) {
                throw new ResponseStatusException(
                        HttpStatus.FORBIDDEN,
                        "Unable to verify cart ownership");
            }

            throw new ResponseStatusException(
                    HttpStatus.SERVICE_UNAVAILABLE,
                    "User Service is unavailable");

        } catch (RestClientException ex) {
            throw new ResponseStatusException(
                    HttpStatus.SERVICE_UNAVAILABLE,
                    "Unable to communicate with User Service");
        }

        if (profile == null || profile.id() == null
                || !profile.id().equals(userId)) {

            throw new ResponseStatusException(
                    HttpStatus.FORBIDDEN,
                    "You are not authorized to access this cart");
        }
    }
}
