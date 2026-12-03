package config;

import static io.gatling.javaapi.core.CoreDsl.*;
import static io.gatling.javaapi.http.HttpDsl.*;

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

    public static HttpProtocolBuilder httpProtocol() {
        return http
                .baseUrl(GATEWAY_URL)
                .acceptHeader("application/json")
                .contentTypeHeader("application/json");
    }

    public static ChainBuilder authenticate(String username, String password) {
        return exec(http("Authenticate (" + username + ")")
                .post(TOKEN_URL)
                .header("Content-Type", "application/x-www-form-urlencoded")
                .formParam("grant_type", "password")
                .formParam("client_id", CLIENT_ID)
                .formParam("username", username)
                .formParam("password", password)
                .check(status().is(200))
                .check(jsonPath("$.access_token").saveAs("accessToken")))
                .exitHereIfFailed();
    }

    private gatlingconfig() {}
}