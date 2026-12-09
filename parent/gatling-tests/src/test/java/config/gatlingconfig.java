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

    public static HttpProtocolBuilder httpProtocol() {
        return http
                .baseUrl(GATEWAY_URL)
                .acceptHeader("application/json")
                .contentTypeHeader("application/json");
    }

    public static ChainBuilder authenticate(String username, String password) {
        return exec(session -> {
            String token = TOKEN_CACHE.computeIfAbsent(username, u -> fetchToken(u, password));
            String userId = USER_ID_CACHE.computeIfAbsent(username, u -> fetchUserId(token));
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

    private static String fetchUserId(String token) {
        try {
            HttpRequest request = HttpRequest.newBuilder()
                    .uri(URI.create(GATEWAY_URL + "/certainlyinstock/users/me"))
                    .header("Authorization", "Bearer " + token)
                    .header("Accept", "application/json")
                    .timeout(Duration.ofSeconds(10))
                    .GET()
                    .build();

            HttpResponse<String> response =
                    HTTP_CLIENT.send(request, HttpResponse.BodyHandlers.ofString());

            if (response.statusCode() == 200) {
                Matcher matcher = USER_ID_PATTERN.matcher(response.body());
                if (matcher.find()) {
                    return matcher.group(1);
                }
            }
        } catch (Exception ignored) {
            // Fall back to default seeded user ID
        }
        return System.getProperty("customerUserId", "1");
    }

    private gatlingconfig() {}
}