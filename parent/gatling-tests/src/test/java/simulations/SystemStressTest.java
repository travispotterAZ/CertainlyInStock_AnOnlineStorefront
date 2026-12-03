package simulations;

import static config.gatlingconfig.*;
import static io.gatling.javaapi.core.CoreDsl.*;

import java.time.Duration;

import chains.authchains;
import chains.cartchains;
import chains.orderchains;
import chains.productchains;
import chains.userchains;
import io.gatling.javaapi.core.ScenarioBuilder;
import io.gatling.javaapi.core.Simulation;

public class SystemStressTest extends Simulation {

    private static final int USERS =
            Integer.parseInt(System.getProperty("users", "20"));
    private static final int DURATION_SECONDS =
            Integer.parseInt(System.getProperty("duration", "30"));

    // 1. Concurrent Customer Journey across Product, Cart, and Order (+ JWT propagation)
    private final ScenarioBuilder customerE2E = scenario("Customer E2E Journey")
            .exec(authenticate(CUSTOMER_USER, CUSTOMER_PASSWORD))
            .during(Duration.ofSeconds(DURATION_SECONDS)).on(
                    group("Product Service").on(
                                    exec(productchains.browseAndViewProduct)
                            )
                            .pause(Duration.ofMillis(150), Duration.ofMillis(400))
                            .group("Cart Service").on(
                                    exec(cartchains.getCart)
                            )
                            .pause(Duration.ofMillis(150), Duration.ofMillis(400))
                            .group("Order Service").on(
                                    exec(orderchains.checkoutPreview)
                                            .exec(orderchains.createAndReadPayment)
                            )
                            .pause(Duration.ofMillis(200), Duration.ofMillis(600))
            );

    // 2. Single-user Cart CRUD loop (avoids concurrent write collisions on userId 1)
    private final ScenarioBuilder cartWriteFlow = scenario("Cart Write Lifecycle")
            .exec(authenticate(CUSTOMER_USER, CUSTOMER_PASSWORD))
            .exec(productchains.browseProducts)
            .exec(cartchains.clearCart)
            .during(Duration.ofSeconds(DURATION_SECONDS)).on(
                    group("Cart Service (Writes)").on(
                                    exec(cartchains.addUpdateRemoveItem)
                            )
                            .pause(Duration.ofMillis(200), Duration.ofMillis(500))
            );

    // 3. Admin Operations across User and Order services
    private final ScenarioBuilder adminFlow = scenario("Admin Operations")
            .exec(authenticate(ADMIN_USER, ADMIN_PASSWORD))
            .during(Duration.ofSeconds(DURATION_SECONDS)).on(
                    group("User Service (Admin)").on(
                                    exec(userchains.listAllUsersAdmin)
                            )
                            .pause(Duration.ofMillis(200), Duration.ofMillis(500))
                            .group("Order Service (Admin)").on(
                                    exec(orderchains.listAllPayments)
                                            .exec(orderchains.adminCreateReadDeletePayment)
                            )
                            .pause(Duration.ofMillis(300), Duration.ofMillis(800))
            );

    // 4. Cross-Service RBAC Validation (401 and 403 across all protected services)
    private final ScenarioBuilder securityChecks = scenario("System RBAC Validation")
            .group("Security 401 (Unauthenticated)").on(
                    exec(productchains.unauthenticatedCreateExpect401)
                            .exec(cartchains.unauthenticatedExpect401)
                            .exec(userchains.unauthenticatedExpect401)
                            .exec(orderchains.unauthenticatedExpect401)
            )
            .exec(authenticate(CUSTOMER_USER, CUSTOMER_PASSWORD))
            .group("Security 403 (Forbidden as Customer)").on(
                    exec(productchains.customerDeleteExpect403)
                            .exec(userchains.customerListExpect403)
                            .exec(orderchains.customerListExpect403)
            );

    // 5. Low-rate Auth Service smoke test (runs once per user to avoid flooding Keycloak)
    private final ScenarioBuilder authSmoke = scenario("Auth Service Smoke")
            .group("Auth Service").on(
                    exec(authchains.registerAndResetSmoke)
            );

    {
        setUp(
                customerE2E.injectOpen(rampUsers((int) Math.max(1, USERS * 0.65)).during(Duration.ofSeconds(10))),
                cartWriteFlow.injectOpen(atOnceUsers(1)),
                adminFlow.injectOpen(rampUsers((int) Math.max(1, USERS * 0.25)).during(Duration.ofSeconds(10))),
                securityChecks.injectOpen(atOnceUsers((int) Math.max(1, USERS * 0.10))),
                authSmoke.injectOpen(rampUsers(3).during(Duration.ofSeconds(10)))
        ).protocols(httpProtocol())
                .assertions(
                        global().responseTime().percentile3().lt(3000),
                        global().successfulRequests().percent().gt(95.0)
                );
    }
}