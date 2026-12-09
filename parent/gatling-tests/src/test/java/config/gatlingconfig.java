package config;

import static io.gatling.javaapi.core.CoreDsl.*;
import static io.gatling.javaapi.http.HttpDsl.*;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import io.gatling.javaapi.core.ChainBuilder;
import io.gatling.javaapi.http.HttpProtocolBuilder;

public final class gatlingconfig {

    public static final String GATEWAY_URL =
            System.getProperty("gatewayUrl", "http://localhost:8086");

    public static final String TOKEN_URL =
            System.getProperty("tokenUrl",
                    "http://localhost:8180/realms/certainlyinstock/protocol/openid-connect/token");

    public static final String CLIENT_ID =
            System.getProperty("clientId", "certainlyinstock-api");

    public static final String ADMIN_USER        = "admin@certainlyinstock.local";
    public static final String ADMIN_PASSWORD    = "admin1234";
    public static final String CUSTOMER_USER     = "customer@certainlyinstock.local";
    public static final String CUSTOMER_PASSWORD = "customer1234";

    private static final HttpClient HTTP_CLIENT = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10))
            .build();
    private static final Map<String, String> TOKEN_CACHE = new ConcurrentHashMap<>();
    private static final Map<String, String> USER_ID_CACHE = new ConcurrentHashMap<>();
    private static final Pattern ACCESS_TOKEN_PATTERN =
            Pattern.compile("\"access_token\"\\s*:\\s*\"([^\"]+)\"");
    private static final Pattern USER_ID_PATTERN =
            Pattern.compile("\"id\"\\s*:\\s*(\\d+)");
    private static final Pattern SUB_PATTERN =
            Pattern.compile("\"sub\"\\s*:\\s*\"([^\"]+)\"");
    private static final Pattern JSON_OBJECT_PATTERN =
            Pattern.compile("\\{[^{}]*\\}");

    public static HttpProtocolBuilder httpProtocol() {
        return http
                .baseUrl(GATEWAY_URL)
                .acceptHeader("application/json")
                .contentTypeHeader("application/json");
    }

    public static ChainBuilder authenticate(String username, String password) {
        return exec(session -> {
            String token = TOKEN_CACHE.computeIfAbsent(username, u -> fetchToken(u, password));
            String userId = USER_ID_CACHE.computeIfAbsent(username, u -> resolveOrSyncUserId(u, token));
            return session
                    .set("accessToken", token)
                    .set("customerUserId", userId);
        });
    }

    private static String fetchToken(String username, String password) {
        try {
            String form = "grant_type=password"
                    + "&client_id=" + URLEncoder.encode(CLIENT_ID, StandardCharsets.UTF_8)
                    + "&username=" + URLEncoder.encode(username, StandardCharsets.UTF_8)
                    + "&password=" + URLEncoder.encode(password, StandardCharsets.UTF_8);

            HttpRequest request = HttpRequest.newBuilder()
                    .uri(URI.create(TOKEN_URL))
                    .header("Content-Type", "application/x-www-form-urlencoded")
                    .timeout(Duration.ofSeconds(15))
                    .POST(HttpRequest.BodyPublishers.ofString(form))
                    .build();

            HttpResponse<String> response =
                    HTTP_CLIENT.send(request, HttpResponse.BodyHandlers.ofString());

            if (response.statusCode() != 200) {
                throw new IllegalStateException(
                        "Keycloak login failed for " + username
                                + " (HTTP " + response.statusCode() + "): " + response.body());
            }

            Matcher matcher = ACCESS_TOKEN_PATTERN.matcher(response.body());
            if (!matcher.find()) {
                throw new IllegalStateException("access_token missing in Keycloak response");
            }
            return matcher.group(1);
        } catch (Exception e) {
            throw new RuntimeException("Failed to authenticate " + username, e);
        }
    }

    private static String resolveOrSyncUserId(String username, String token) {
        if (!CUSTOMER_USER.equals(username)) {
            return System.getProperty("customerUserId", "1");
        }
        try {
            String existingMeId = lookupCurrentUserId(token);
            if (existingMeId != null) {
                return existingMeId;
            }

            String syncedId = syncOrCreateCustomerProfile(token);
            if (syncedId != null) {
                return syncedId;
            }
        } catch (Exception e) {
            System.err.println("[gatlingconfig] Failed to resolve/sync customer profile: " + e.getMessage());
        }
        return System.getProperty("customerUserId", "1");
    }

    private static String lookupCurrentUserId(String token) throws Exception {
        HttpRequest getMe = HttpRequest.newBuilder()
                .uri(URI.create(GATEWAY_URL + "/certainlyinstock/users/me"))
                .header("Authorization", "Bearer " + token)
                .header("Accept", "application/json")
                .timeout(Duration.ofSeconds(10))
                .GET()
                .build();

        HttpResponse<String> response =
                HTTP_CLIENT.send(getMe, HttpResponse.BodyHandlers.ofString());

        if (response.statusCode() == 200) {
            Matcher matcher = USER_ID_PATTERN.matcher(response.body());
            if (matcher.find()) {
                return matcher.group(1);
            }
        }
        return null;
    }

    private static String syncOrCreateCustomerProfile(String customerToken) throws Exception {
        String keycloakId = extractJwtSubject(customerToken);
        String adminToken = TOKEN_CACHE.computeIfAbsent(ADMIN_USER, u -> fetchToken(u, ADMIN_PASSWORD));
        String body = """
                {
                  "email": "%s",
                  "keycloakId": "%s",
                  "firstName": "Test",
                  "lastName": "Customer",
                  "role": "CUSTOMER"
                }
                """.formatted(CUSTOMER_USER, keycloakId);

        String createdId = postCreateUser(adminToken, body);
        if (createdId != null) {
            return createdId;
        }

        String existingId = findUserIdByEmail(adminToken, CUSTOMER_USER);
        if (existingId == null) {
            return null;
        }

        HttpRequest updateReq = HttpRequest.newBuilder()
                .uri(URI.create(GATEWAY_URL + "/certainlyinstock/users/updateCredentials/" + existingId))
                .header("Authorization", "Bearer " + adminToken)
                .header("Content-Type", "application/json")
                .header("Accept", "application/json")
                .timeout(Duration.ofSeconds(10))
                .PUT(HttpRequest.BodyPublishers.ofString(body))
                .build();
        HTTP_CLIENT.send(updateReq, HttpResponse.BodyHandlers.ofString());

        String verifiedId = lookupCurrentUserId(customerToken);
        if (verifiedId != null) {
            return verifiedId;
        }

        HttpRequest deleteReq = HttpRequest.newBuilder()
                .uri(URI.create(GATEWAY_URL + "/certainlyinstock/users/delete/" + existingId))
                .header("Authorization", "Bearer " + adminToken)
                .timeout(Duration.ofSeconds(10))
                .DELETE()
                .build();
        HTTP_CLIENT.send(deleteReq, HttpResponse.BodyHandlers.ofString());

        return postCreateUser(adminToken, body);
    }

    private static String postCreateUser(String adminToken, String body) throws Exception {
        HttpRequest createRequest = HttpRequest.newBuilder()
                .uri(URI.create(GATEWAY_URL + "/certainlyinstock/users/create"))
                .header("Authorization", "Bearer " + adminToken)
                .header("Content-Type", "application/json")
                .header("Accept", "application/json")
                .timeout(Duration.ofSeconds(10))
                .POST(HttpRequest.BodyPublishers.ofString(body))
                .build();

        HttpResponse<String> response =
                HTTP_CLIENT.send(createRequest, HttpResponse.BodyHandlers.ofString());

        if (response.statusCode() == 200 || response.statusCode() == 201) {
            Matcher matcher = USER_ID_PATTERN.matcher(response.body());
            if (matcher.find()) {
                return matcher.group(1);
            }
        }
        return null;
    }

    private static String findUserIdByEmail(String adminToken, String email) throws Exception {
        HttpRequest getAll = HttpRequest.newBuilder()
                .uri(URI.create(GATEWAY_URL + "/certainlyinstock/users/getAll"))
                .header("Authorization", "Bearer " + adminToken)
                .header("Accept", "application/json")
                .timeout(Duration.ofSeconds(10))
                .GET()
                .build();

        HttpResponse<String> response =
                HTTP_CLIENT.send(getAll, HttpResponse.BodyHandlers.ofString());

        if (response.statusCode() != 200) {
            return null;
        }

        Matcher objMatcher = JSON_OBJECT_PATTERN.matcher(response.body());
        while (objMatcher.find()) {
            String obj = objMatcher.group();
            if (obj.contains("\"" + email + "\"")) {
                Matcher idMatcher = USER_ID_PATTERN.matcher(obj);
                if (idMatcher.find()) {
                    return idMatcher.group(1);
                }
            }
        }
        return null;
    }

    private static String extractJwtSubject(String jwt) {
        String[] parts = jwt.split("\\.");
        if (parts.length < 2) {
            throw new IllegalStateException("Invalid JWT format");
        }
        String payload = new String(Base64.getUrlDecoder().decode(parts[1]), StandardCharsets.UTF_8);
        Matcher matcher = SUB_PATTERN.matcher(payload);
        if (!matcher.find()) {
            throw new IllegalStateException("sub claim missing from JWT");
        }
        return matcher.group(1);
    }

    private gatlingconfig() {}
}
