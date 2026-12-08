package com.certainlyinstock.product_service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

@SpringBootTest
@ActiveProfiles("test")
@AutoConfigureMockMvc
class InventoryTests {

    private static final String PRODUCTS = "/certainlyinstock/product-service/products";

    @Autowired
    private MockMvc mvc;

    @Autowired
    private JdbcTemplate jdbc;

    @BeforeEach
    void clearData() {
        jdbc.update("DELETE FROM inventory");
        jdbc.update("DELETE FROM product");
    }

    @Test
    void newProductStartsWithZeroStock() throws Exception {
        int pid = createProduct();

        mvc.perform(get(stock(pid)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.pid").value(pid))
                .andExpect(jsonPath("$.qty").value(0))
                .andExpect(jsonPath("$.backorder").value(false));
    }

    @Test
    void adminSetsStockAndAnyoneCanReadIt() throws Exception {
        int pid = createProduct();

        mvc.perform(put(stock(pid)).with(role("ADMIN")).contentType("application/json")
                        .content("{\"qty\":12,\"backorder\":true}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.qty").value(12))
                .andExpect(jsonPath("$.backorder").value(true));

        // Reading needs no token, like the rest of the catalog.
        mvc.perform(get(stock(pid)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.qty").value(12));
        assertThat(jdbc.queryForObject("SELECT qty FROM inventory WHERE pid = ?", Integer.class, pid))
                .isEqualTo(12);
    }

    @Test
    void backorderDefaultsToFalse() throws Exception {
        int pid = createProduct();

        mvc.perform(put(stock(pid)).with(role("ADMIN")).contentType("application/json").content("{\"qty\":3}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.backorder").value(false));
    }

    @Test
    void productWithoutInventoryRowReportsZeroStockWithoutWriting() throws Exception {
        // Products created before inventory existed have no row.
        jdbc.update("INSERT INTO product (category, price, status) VALUES ('Legacy', 5, TRUE)");
        int pid = jdbc.queryForObject("SELECT pid FROM product", Integer.class);

        mvc.perform(get(stock(pid))).andExpect(status().isOk()).andExpect(jsonPath("$.qty").value(0));
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM inventory", Integer.class)).isZero();

        // Setting stock creates the missing row.
        mvc.perform(put(stock(pid)).with(role("ADMIN")).contentType("application/json").content("{\"qty\":4}"))
                .andExpect(status().isOk());
        assertThat(jdbc.queryForObject("SELECT qty FROM inventory WHERE pid = ?", Integer.class, pid))
                .isEqualTo(4);
    }

    @Test
    void invalidQuantityIsRejected() throws Exception {
        int pid = createProduct();

        mvc.perform(put(stock(pid)).with(role("ADMIN")).contentType("application/json").content("{\"qty\":-1}"))
                .andExpect(status().isBadRequest());
        mvc.perform(put(stock(pid)).with(role("ADMIN")).contentType("application/json").content("{}"))
                .andExpect(status().isBadRequest());
        assertThat(jdbc.queryForObject("SELECT qty FROM inventory WHERE pid = ?", Integer.class, pid))
                .isZero();
    }

    @Test
    void stockOfMissingProductIsNotFound() throws Exception {
        mvc.perform(get(stock(99999))).andExpect(status().isNotFound());
        mvc.perform(put(stock(99999)).with(role("ADMIN")).contentType("application/json").content("{\"qty\":1}"))
                .andExpect(status().isNotFound());
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM inventory", Integer.class)).isZero();
    }

    @Test
    void settingStockRequiresAdmin() throws Exception {
        int pid = createProduct();

        mvc.perform(put(stock(pid)).contentType("application/json").content("{\"qty\":1}"))
                .andExpect(status().isUnauthorized());
        mvc.perform(put(stock(pid)).with(role("CUSTOMER")).contentType("application/json").content("{\"qty\":1}"))
                .andExpect(status().isForbidden());
    }

    @Test
    void deletingAProductWithNoStockRemovesItsInventoryRow() throws Exception {
        int pid = createProduct();

        mvc.perform(delete(PRODUCTS + "/" + pid).with(role("ADMIN"))).andExpect(status().isNoContent());
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM inventory", Integer.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM product", Integer.class)).isZero();
    }

    private static String stock(int pid) {
        return PRODUCTS + "/" + pid + "/stock";
    }

    private static RequestPostProcessor role(String role) {
        return jwt().authorities(new SimpleGrantedAuthority("ROLE_" + role));
    }

    private int createProduct() throws Exception {
        String location = mvc.perform(post(PRODUCTS).with(role("ADMIN")).contentType("application/json")
                        .content("{\"category\":\"Books\",\"price\":10,\"status\":true}"))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getHeader("Location");
        return Integer.parseInt(location.substring(location.lastIndexOf('/') + 1));
    }
}
