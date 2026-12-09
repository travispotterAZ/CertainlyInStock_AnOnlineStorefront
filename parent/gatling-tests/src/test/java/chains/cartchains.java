package chains;

import static io.gatling.javaapi.core.CoreDsl.*;
import static io.gatling.javaapi.http.HttpDsl.*;

import io.gatling.javaapi.core.ChainBuilder;

public final class cartchains {

    public static final ChainBuilder getCart =
            exec(http("Get Cart")
                    .get("/users/#{customerUserId}/cart")
                    .header("Authorization", "Bearer #{accessToken}")
                    .check(status().is(200)));

    public static final ChainBuilder clearCart =
            exec(http("Clear Cart")
                    .delete("/users/#{customerUserId}/cart/items")
                    .header("Authorization", "Bearer #{accessToken}")
                    .check(status().is(204)));

    public static final ChainBuilder addUpdateRemoveItem =
            exec(session -> session.contains("productId") ? session : session.set("productId", 1))
                    .exitBlockOnFail().on(
                            exec(http("Add Cart Item")
                                    .post("/users/#{customerUserId}/cart/items")
                                    .header("Authorization", "Bearer #{accessToken}")
                                    .body(StringBody("""
                                    {
                                      "productId": #{productId},
                                      "quantity": 2
                                    }
                                    """))
                                    .check(status().is(201)))
                                    .exec(http("Update Cart Item Quantity")
                                            .put("/users/#{customerUserId}/cart/items/#{productId}")
                                            .header("Authorization", "Bearer #{accessToken}")
                                            .body(StringBody("""
                                    {
                                      "productId": #{productId},
                                      "quantity": 3
                                    }
                                    """))
                                            .check(status().is(200)))
                                    .exec(http("Remove Cart Item")
                                            .delete("/users/#{customerUserId}/cart/items/#{productId}")
                                            .header("Authorization", "Bearer #{accessToken}")
                                            .check(status().is(204)))
                    );

    public static final ChainBuilder unauthenticatedExpect401 =
            exec(http("Cart Unauthenticated (expect 401)")
                    .get("/users/1/cart")
                    .check(status().is(401)));

    private cartchains() {}
}