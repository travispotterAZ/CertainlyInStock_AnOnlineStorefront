package com.certainlyinstock.cart_service;

import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import com.certainlyinstock.cart_service.client.UserClient;
import com.certainlyinstock.cart_service.dto.UserProfileResponse;

@SpringBootTest
@ActiveProfiles("test")
@AutoConfigureMockMvc
class SecurityRulesTests {

    @Autowired
    private MockMvc mvc;

    @MockitoBean
    private UserClient userClient;

    private static RequestPostProcessor role(String role) {
        return jwt().authorities(new SimpleGrantedAuthority("ROLE_" + role));
    }

    @Test
    void cartRequiresAToken() throws Exception {
        mvc.perform(get("/users/1/cart")).andExpect(status().isUnauthorized());
    }

    @Test
    void customersPassSecurity() throws Exception {
        when(userClient.getCurrentUser()).thenReturn(new UserProfileResponse(1L));

        mvc.perform(get("/users/1/cart").with(role("CUSTOMER"))).andExpect(status().isOk());
    }

    @Test
    void customerCannotReadAnotherUsersCart() throws Exception {
        when(userClient.getCurrentUser()).thenReturn(new UserProfileResponse(1L));

        mvc.perform(get("/users/2/cart").with(role("CUSTOMER"))).andExpect(status().isForbidden());
    }

    @Test
    void tokensWithoutAStoreRoleAreForbidden() throws Exception {
        mvc.perform(get("/users/1/cart").with(role("SOMETHING_ELSE"))).andExpect(status().isForbidden());
    }
}
