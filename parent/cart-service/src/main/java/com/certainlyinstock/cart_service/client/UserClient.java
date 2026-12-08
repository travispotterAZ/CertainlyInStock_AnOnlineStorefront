package com.certainlyinstock.cart_service.client;

import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import com.certainlyinstock.cart_service.dto.UserProfileResponse;

@Component
public class UserClient {

    private final RestClient userRestClient;

    public UserClient(RestClient userRestClient) {
        this.userRestClient = userRestClient;
    }

    public UserProfileResponse getCurrentUser() {
        return userRestClient.get()
                .uri("/certainlyinstock/users/me")
                .retrieve()
                .body(UserProfileResponse.class);
    }
}