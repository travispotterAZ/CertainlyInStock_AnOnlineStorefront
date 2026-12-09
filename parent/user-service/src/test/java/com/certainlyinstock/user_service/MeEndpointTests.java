package com.certainlyinstock.user_service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import com.certainlyinstock.user_service.Entity.Role;
import com.certainlyinstock.user_service.Entity.User;
import com.certainlyinstock.user_service.Repository.UserRepository;

/** GET /me returns the caller's profile, creating it from the token on first use. */
class MeEndpointTests {

    private static final String ME = "/certainlyinstock/users/me";

    private static RequestPostProcessor token(String sub, String email, String role) {
        return jwt()
                .jwt(j -> j.subject(sub)
                        .claim("email", email)
                        .claim("given_name", "Casey")
                        .claim("family_name", "Customer"))
                .authorities(new SimpleGrantedAuthority("ROLE_" + role));
    }

    private static User profile(String keycloakId, String email) {
        User user = new User();
        user.setKeycloakId(keycloakId);
        user.setEmail(email);
        user.setFirstName("Old");
        user.setLastName("Profile");
        user.setRole(Role.CUSTOMER);
        return user;
    }

    /** Default settings, as in prod: re-linking by email is off. */
    @Nested
    @SpringBootTest
    @AutoConfigureMockMvc
    class Default {

        @Autowired
        private MockMvc mvc;

        @Autowired
        private UserRepository users;

        @BeforeEach
        void clean() {
            users.deleteAll();
        }

        @Test
        void createsTheProfileOnFirstUse() throws Exception {
            mvc.perform(get(ME).with(token("kc-1", "casey@example.com", "CUSTOMER")))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.keycloakId").value("kc-1"))
                    .andExpect(jsonPath("$.email").value("casey@example.com"))
                    .andExpect(jsonPath("$.firstName").value("Casey"))
                    .andExpect(jsonPath("$.lastName").value("Customer"))
                    .andExpect(jsonPath("$.role").value("CUSTOMER"));

            assertThat(users.findByKeycloakId("kc-1")).isPresent();
        }

        @Test
        void returnsTheSameProfileOnLaterCalls() throws Exception {
            mvc.perform(get(ME).with(token("kc-1", "casey@example.com", "CUSTOMER")))
                    .andExpect(status().isOk());
            Long id = users.findByKeycloakId("kc-1").orElseThrow().getId();

            mvc.perform(get(ME).with(token("kc-1", "casey@example.com", "CUSTOMER")))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.id").value(id));

            assertThat(users.count()).isEqualTo(1);
        }

        @Test
        void adminsGetTheAdminRole() throws Exception {
            mvc.perform(get(ME).with(token("kc-admin", "admin@example.com", "ADMIN")))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.role").value("ADMIN"));
        }

        @Test
        void aTokenWithoutAnEmailCannotCreateAProfile() throws Exception {
            mvc.perform(get(ME).with(jwt().jwt(j -> j.subject("kc-2"))
                            .authorities(new SimpleGrantedAuthority("ROLE_CUSTOMER"))))
                    .andExpect(status().isNotFound());

            assertThat(users.count()).isZero();
        }

        @Test
        void anEmailOwnedByAnotherAccountIsAConflict() throws Exception {
            users.save(profile("kc-old", "casey@example.com"));

            mvc.perform(get(ME).with(token("kc-new", "casey@example.com", "CUSTOMER")))
                    .andExpect(status().isConflict());

            assertThat(users.findByEmail("casey@example.com").orElseThrow().getKeycloakId())
                    .isEqualTo("kc-old");
        }

        @Test
        void stillRequiresAToken() throws Exception {
            mvc.perform(get(ME)).andExpect(status().isUnauthorized());
        }
    }

    /** The dev profile's setting: a profile follows its email to a re-imported Keycloak account. */
    @Nested
    @SpringBootTest
    @AutoConfigureMockMvc
    @TestPropertySource(properties = "users.relink-by-email=true")
    class RelinkByEmail {

        @Autowired
        private MockMvc mvc;

        @Autowired
        private UserRepository users;

        @BeforeEach
        void clean() {
            users.deleteAll();
        }

        @Test
        void movesTheExistingProfileToTheNewKeycloakId() throws Exception {
            Long id = users.save(profile("kc-old", "casey@example.com")).getId();

            mvc.perform(get(ME).with(token("kc-new", "casey@example.com", "CUSTOMER")))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.id").value(id))
                    .andExpect(jsonPath("$.keycloakId").value("kc-new"));

            assertThat(users.count()).isEqualTo(1);
        }
    }
}
