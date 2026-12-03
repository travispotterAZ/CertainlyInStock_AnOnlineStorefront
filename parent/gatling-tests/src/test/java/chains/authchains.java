package chains;

import static io.gatling.javaapi.core.CoreDsl.*;
import static io.gatling.javaapi.http.HttpDsl.*;

import java.util.UUID;

import io.gatling.javaapi.core.ChainBuilder;

public final class authchains {

    public static final ChainBuilder registerNewCustomer =
            exec(session -> session
                    .set("newUserEmail", "gatling." + UUID.randomUUID() + "@example.com")
                    .set("newUserPassword", "TestPass1234!"))
                    .exec(http("Register Customer")
                            .post("/auth/register")
                            .body(StringBody("""
                            {
                              "email": "#{newUserEmail}",
                              "password": "#{newUserPassword}",
                              "firstName": "Gatling",
                              "lastName": "Shopper"
                            }
                            """))
                            .check(status().is(201))
                            .check(jsonPath("$.keycloakId").exists()));

    public static final ChainBuilder requestPasswordReset =
            exec(http("Request Password Reset")
                    .post("/auth/password-reset")
                    .body(StringBody("""
                            {
                              "email": "#{newUserEmail}"
                            }
                            """))
                    .check(status().is(202)));

    public static final ChainBuilder registerAndResetSmoke =
            exitBlockOnFail().on(
                    exec(registerNewCustomer)
                            .exec(requestPasswordReset)
            );

    private authchains() {}
}