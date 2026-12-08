package simulations;

import static io.gatling.javaapi.core.CoreDsl.*;
import static io.gatling.javaapi.http.HttpDsl.*;

import java.time.Duration;
import java.util.Iterator;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Supplier;
import java.util.stream.Stream;

import io.gatling.javaapi.core.*;
import io.gatling.javaapi.http.*;

/**
 * Scalability test: ramps from 1 to a high number of concurrent users to test
 * throughput and response times of the order-service behind the API gateway.
 *
 * <h3>Run</h3>
 * <pre>
 * cd parent/order-service
 * mvn gatling:test "-Dgatling.simulationClass=simulations.ScalabilityTest"
 * mvn gatling:test "-Dgatling.simulationClass=simulations.ScalabilityTest" "-DmaxUsers=50" "-Dduration=60"
 * </pre>
 */
public class ScalabilityTest extends Simulation {

    private static final String GATEWAY_URL =
            System.getProperty("gatewayUrl", "http://localhost:8086");

    private static final String TOKEN_URL =
            System.getProperty("tokenUrl",
                    "http://localhost:8180/realms/certainlyinstock/protocol/openid-connect/token");

    private static final String CLIENT_ID =
            System.getProperty("clientId", "certainlyinstock-api");

    private static final int MAX_USERS =
            Integer.parseInt(System.getProperty("maxUsers", "20"));

    private static final int RAMP_SECONDS =
            Integer.parseInt(System.getProperty("rampSeconds", "10"));

    private static final int DURATION_SECONDS =
            Integer.parseInt(System.getProperty("duration", "30"));

    private static final Iterator<Map<String, Object>> paymentFeeder =
            Stream.generate((Supplier<Map<String, Object>>) () -> Map.of(
                    "orderId",       (Object) ThreadLocalRandom.current().nextLong(1, 10_000),
                    "userId",        (Object) ThreadLocalRandom.current().nextLong(1, 100),
                    "amount",        (Object) String.format("%.2f", ThreadLocalRandom.current().nextDouble(1, 500)),
                    "paymentMethod", (Object) "CREDIT_CARD"
            )).iterator();

    private final HttpProtocolBuilder httpProtocol = http
            .baseUrl(GATEWAY_URL)
            .acceptHeader("application/json")
            .contentTypeHeader("application/json");

    private final ScenarioBuilder scn = scenario("Scalability Ramp")
            // 1. Authenticate with Keycloak to obtain a valid Bearer token
            .exec(http("Get Token")
                    .post(TOKEN_URL)
                    .header("Content-Type", "application/x-www-form-urlencoded")
                    .formParam("grant_type", "password")
                    .formParam("client_id", CLIENT_ID)
                    .formParam("username", "customer@certainlyinstock.local")
                    .formParam("password", "customer1234")
                    .check(status().is(200))
                    .check(jsonPath("$.access_token").saveAs("accessToken")))
            // 2. Loop for the configured duration: create payment -> read it back
            .during(Duration.ofSeconds(DURATION_SECONDS)).on(
                    feed(paymentFeeder)
                            .exec(http("POST /api/payments")
                                    .post("/api/payments")
                                    .header("Authorization", "Bearer #{accessToken}")
                                    .body(StringBody("""
                                            {
                                              "orderId": #{orderId},
                                              "userId": #{userId},
                                              "amount": #{amount},
                                              "paymentMethod": "#{paymentMethod}",
                                              "status": "COMPLETED"
                                            }
                                            """))
                                    .check(status().is(201))
                                    .check(jsonPath("$.id").saveAs("paymentId")))
                            .pause(Duration.ofMillis(100), Duration.ofMillis(400))
                            .exec(http("GET /api/payments/{id}")
                                    .get("/api/payments/#{paymentId}")
                                    .header("Authorization", "Bearer #{accessToken}")
                                    .check(status().is(200)))
                            .pause(Duration.ofMillis(100), Duration.ofMillis(400))
            );

    {
        setUp(
                scn.injectOpen(
                        rampUsers(MAX_USERS).during(Duration.ofSeconds(RAMP_SECONDS))
                )
        ).protocols(httpProtocol)
         .assertions(
                 global().responseTime().percentile3().lt(5000),  // p95 < 5 s
                 global().successfulRequests().percent().gt(90.0) // >90% success
         );
    }
}
