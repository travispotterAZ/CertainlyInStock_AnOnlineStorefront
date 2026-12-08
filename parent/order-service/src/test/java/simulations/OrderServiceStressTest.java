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
 * Gatling stress test for the order-service (payments API).
 *
 * <p>The simulation authenticates against Keycloak to obtain real JWT bearer tokens
 * and exercises the payments CRUD through the API gateway, verifying that:
 * <ul>
 *   <li>Authentication &amp; authorization work under load.</li>
 *   <li>Bearer tokens propagate correctly to the service behind the gateway.</li>
 *   <li>The system scales and remains resilient under concurrent traffic.</li>
 * </ul>
 *
 * <h3>Run</h3>
 * <pre>
 * cd parent/order-service
 * mvn gatling:test                                                      # default: 10 users, 60 s
 * mvn gatling:test "-Dusers=50" "-Dduration=120"                         # override
 * </pre>
 */
public class OrderServiceStressTest extends Simulation {

    private static final String GATEWAY_URL =
            System.getProperty("gatewayUrl", "http://localhost:8086");

    private static final String TOKEN_URL =
            System.getProperty("tokenUrl",
                    "http://localhost:8180/realms/certainlyinstock/protocol/openid-connect/token");

    private static final String CLIENT_ID =
            System.getProperty("clientId", "certainlyinstock-api");

    private static final String ADMIN_USER        = "admin@certainlyinstock.local";
    private static final String ADMIN_PASSWORD    = "admin1234";
    private static final String CUSTOMER_USER     = "customer@certainlyinstock.local";
    private static final String CUSTOMER_PASSWORD = "customer1234";

    private static final int USERS =
            Integer.parseInt(System.getProperty("users", "10"));
    private static final int DURATION_SECONDS =
            Integer.parseInt(System.getProperty("duration", "60"));

    private static final Iterator<Map<String, Object>> paymentFeeder =
            Stream.generate((Supplier<Map<String, Object>>) () -> Map.of(
                    "orderId",       (Object) ThreadLocalRandom.current().nextLong(1, 10_000),
                    "userId",        (Object) ThreadLocalRandom.current().nextLong(1, 100),
                    "amount",        (Object) String.format("%.2f", ThreadLocalRandom.current().nextDouble(1, 500)),
                    "paymentMethod", (Object) (ThreadLocalRandom.current().nextBoolean() ? "CREDIT_CARD" : "DEBIT_CARD"),
                    "status",        (Object) "COMPLETED"
            )).iterator();

    private final HttpProtocolBuilder httpProtocol = http
            .baseUrl(GATEWAY_URL)
            .acceptHeader("application/json")
            .contentTypeHeader("application/json");

    private static ChainBuilder authenticate(String username, String password) {
        return exec(http("Authenticate (" + username + ")")
                .post(TOKEN_URL)
                .header("Content-Type", "application/x-www-form-urlencoded")
                .formParam("grant_type", "password")
                .formParam("client_id", CLIENT_ID)
                .formParam("username", username)
                .formParam("password", password)
                .check(status().is(200))
                .check(jsonPath("$.access_token").saveAs("accessToken")));
    }

    private static final ChainBuilder createPayment =
            feed(paymentFeeder)
                    .exec(http("Create Payment")
                            .post("/api/payments")
                            .header("Authorization", "Bearer #{accessToken}")
                            .body(StringBody("""
                                    {
                                      "orderId": #{orderId},
                                      "userId": #{userId},
                                      "amount": #{amount},
                                      "paymentMethod": "#{paymentMethod}",
                                      "status": "#{status}"
                                    }
                                    """))
                            .check(status().is(201))
                            .check(jsonPath("$.id").saveAs("paymentId")));

    private static final ChainBuilder getPaymentById =
            exec(http("Get Payment By ID")
                    .get("/api/payments/#{paymentId}")
                    .header("Authorization", "Bearer #{accessToken}")
                    .check(status().is(200)));

    private static final ChainBuilder listAllPayments =
            exec(http("List All Payments (ADMIN)")
                    .get("/api/payments")
                    .header("Authorization", "Bearer #{accessToken}")
                    .check(status().is(200)));

    private static final ChainBuilder deletePayment =
            exec(http("Delete Payment (ADMIN)")
                    .delete("/api/payments/#{paymentId}")
                    .header("Authorization", "Bearer #{accessToken}")
                    .check(status().is(204)));

    private static final ChainBuilder unauthenticatedRequest =
            exec(http("Unauthenticated Request (expect 401)")
                    .get("/api/payments")
                    .check(status().is(401)));

    private static final ChainBuilder forbiddenRequest =
            exec(http("Forbidden Request (CUSTOMER -> list, expect 403)")
                    .get("/api/payments")
                    .header("Authorization", "Bearer #{accessToken}")
                    .check(status().is(403)));

    private final ScenarioBuilder customerScenario = scenario("Customer Flow")
            .exec(authenticate(CUSTOMER_USER, CUSTOMER_PASSWORD))
            .during(Duration.ofSeconds(DURATION_SECONDS))
            .on(
                    exec(createPayment)
                            .pause(Duration.ofMillis(200), Duration.ofMillis(800))
                            .exec(getPaymentById)
                            .pause(Duration.ofMillis(200), Duration.ofMillis(800))
            );

    private final ScenarioBuilder adminScenario = scenario("Admin Flow")
            .exec(authenticate(ADMIN_USER, ADMIN_PASSWORD))
            .during(Duration.ofSeconds(DURATION_SECONDS))
            .on(
                    exec(listAllPayments)
                            .pause(Duration.ofMillis(300), Duration.ofMillis(1000))
                            .exec(createPayment)
                            .pause(Duration.ofMillis(200))
                            .exec(getPaymentById)
                            .pause(Duration.ofMillis(200))
                            .exec(deletePayment)
                            .pause(Duration.ofMillis(300), Duration.ofMillis(1000))
            );

    private final ScenarioBuilder securityScenario = scenario("Security Validation")
            .exec(unauthenticatedRequest)
            .pause(Duration.ofMillis(500))
            .exec(authenticate(CUSTOMER_USER, CUSTOMER_PASSWORD))
            .exec(forbiddenRequest);

    {
        setUp(
                customerScenario.injectOpen(
                        rampUsers((int) Math.max(1, USERS * 0.7)).during(Duration.ofSeconds(10))
                ),
                adminScenario.injectOpen(
                        rampUsers((int) Math.max(1, USERS * 0.2)).during(Duration.ofSeconds(10))
                ),
                securityScenario.injectOpen(
                        atOnceUsers(Math.max(1, (int) (USERS * 0.1)))
                )
        ).protocols(httpProtocol)
         .assertions(
                 global().responseTime().percentile3().lt(3000),
                 global().successfulRequests().percent().gt(95.0)
         );
    }
}
