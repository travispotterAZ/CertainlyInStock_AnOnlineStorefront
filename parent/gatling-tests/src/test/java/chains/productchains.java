package chains;

import static io.gatling.javaapi.core.CoreDsl.*;
import static io.gatling.javaapi.http.HttpDsl.*;

import io.gatling.javaapi.core.ChainBuilder;

public final class productchains {

    private static final String BASE = "/certainlyinstock/product-service/products";

    public static final ChainBuilder browseProducts =
            exec(http("Browse Products (Public)")
                    .get(BASE)
                    .check(status().is(200))
                    .check(jsonPath("$[0].pid").optional().saveAs("productId")));

    public static final ChainBuilder getProductById =
            doIf(session -> session.contains("productId")).then(
                    exec(http("Get Product By ID (Public)")
                            .get(BASE + "/#{productId}")
                            .check(status().is(200)))
            );

    public static final ChainBuilder browseAndViewProduct =
            exec(browseProducts)
                    .exec(getProductById);

    public static final ChainBuilder unauthenticatedCreateExpect401 =
            exec(http("Product Unauthenticated Create (expect 401)")
                    .post(BASE)
                    .body(StringBody("{}"))
                    .check(status().is(401)));

    public static final ChainBuilder customerDeleteExpect403 =
            exec(http("Product Customer Delete (expect 403)")
                    .delete(BASE + "/1")
                    .header("Authorization", "Bearer #{accessToken}")
                    .check(status().is(403)));

    private productchains() {}
}