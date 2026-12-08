package chains;

import static io.gatling.javaapi.core.CoreDsl.*;
import static io.gatling.javaapi.http.HttpDsl.*;

import java.util.concurrent.ThreadLocalRandom;

import io.gatling.javaapi.core.ChainBuilder;

public final class orderchains {

    public static final ChainBuilder checkoutPreview =
            exec(http("Checkout Preview (JWT -> cart-service)")
                    .get("/api/payments/checkout-preview/#{customerUserId}")
                    .header("Authorization", "Bearer #{accessToken}")
                    .check(status().is(200)));

    public static final ChainBuilder createPayment =
            exec(session -> session
                    .set("orderId", ThreadLocalRandom.current().nextLong(1, 10_000))
                    .set("userId", ThreadLocalRandom.current().nextLong(1, 100))
                    .set("amount", String.format("%.2f", ThreadLocalRandom.current().nextDouble(1, 500)))
                    .set("paymentMethod", ThreadLocalRandom.current().nextBoolean() ? "CREDIT_CARD" : "DEBIT_CARD")
                    .set("status", "COMPLETED"))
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

    public static final ChainBuilder getPaymentById =
            exec(http("Get Payment By ID")
                    .get("/api/payments/#{paymentId}")
                    .header("Authorization", "Bearer #{accessToken}")
                    .check(status().is(200)));

    public static final ChainBuilder listAllPayments =
            exec(http("List All Payments (ADMIN)")
                    .get("/api/payments")
                    .header("Authorization", "Bearer #{accessToken}")
                    .check(status().is(200)));

    public static final ChainBuilder deletePayment =
            exec(http("Delete Payment (ADMIN)")
                    .delete("/api/payments/#{paymentId}")
                    .header("Authorization", "Bearer #{accessToken}")
                    .check(status().is(204)));

    // Safe create -> read flow: skips GET if POST failed so paymentId is never missing
    // Safe create -> read flow: skips GET if POST failed so paymentId is never missing
    public static final ChainBuilder createAndReadPayment =
            exitBlockOnFail().on(
                    exec(createPayment)
                            .exec(getPaymentById)
            );

    // Safe admin lifecycle: create -> read -> delete
    public static final ChainBuilder adminCreateReadDeletePayment =
            exitBlockOnFail().on(
                    exec(createPayment)
                            .exec(getPaymentById)
                            .exec(deletePayment)
            );

    public static final ChainBuilder unauthenticatedExpect401 =
            exec(http("Order Unauthenticated (expect 401)")
                    .get("/api/payments")
                    .check(status().is(401)));

    public static final ChainBuilder customerListExpect403 =
            exec(http("Order Customer List (expect 403)")
                    .get("/api/payments")
                    .header("Authorization", "Bearer #{accessToken}")
                    .check(status().is(403)));

    private orderchains() {}
}