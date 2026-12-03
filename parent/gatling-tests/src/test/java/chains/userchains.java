package chains;

import static io.gatling.javaapi.core.CoreDsl.*;
import static io.gatling.javaapi.http.HttpDsl.*;

import io.gatling.javaapi.core.ChainBuilder;

public final class userchains {

    private static final String BASE = "/certainlyinstock/users";

    public static final ChainBuilder listAllUsersAdmin =
            exec(http("List All Users (ADMIN)")
                    .get(BASE + "/getAll")
                    .header("Authorization", "Bearer #{accessToken}")
                    .check(status().is(200)));

    public static final ChainBuilder unauthenticatedExpect401 =
            exec(http("User Unauthenticated (expect 401)")
                    .get(BASE + "/getAll")
                    .check(status().is(401)));

    public static final ChainBuilder customerListExpect403 =
            exec(http("User Customer List (expect 403)")
                    .get(BASE + "/getAll")
                    .header("Authorization", "Bearer #{accessToken}")
                    .check(status().is(403)));

    private userchains() {}
}