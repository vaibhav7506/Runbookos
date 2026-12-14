package com.vaibhav.runbookos.apitests.support;

import static io.restassured.RestAssured.given;
import static io.restassured.module.jsv.JsonSchemaValidator.matchesJsonSchemaInClasspath;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.lessThan;

import io.restassured.response.Response;
import java.util.Map;
import java.util.UUID;

public final class TenantSessionFixture {

  public record SessionContext(
      String email,
      String password,
      String userId,
      String organizationId,
      String accessToken,
      String refreshCookie) {}

  private TenantSessionFixture() {}

  public static SessionContext createDemoTenant(RequestSpecFactory specs, String label) {
    long maxMs = specs.config().maxResponseMs();
    String unique = label + "-" + UUID.randomUUID().toString().substring(0, 8);
    String email = "qa-" + unique + "@runbookos-test.example.com";
    String password = "RestAssured!StrongPassword2026";

    Response signup =
        given()
            .spec(specs.anonymousJson())
            .body(
                Map.of(
                    "email", email,
                    "password", password,
                    "displayName", "QA Engineer " + unique))
            .when()
            .post("/api/auth/signup")
            .then()
            .statusCode(200)
            .time(lessThan(maxMs))
            .body(matchesJsonSchemaInClasspath("schemas/auth-response.json"))
            .extract()
            .response();

    String initialToken = signup.path("accessToken");
    String userId = signup.path("user.id");
    String refreshCookie = signup.getCookie("runbookos_refresh");

    String orgId =
        given()
            .spec(specs.bearerJson(initialToken))
            .body(Map.of("name", "QA Org " + unique, "demoMode", true))
            .when()
            .post("/api/organizations")
            .then()
            .statusCode(201)
            .time(lessThan(maxMs))
            .body(matchesJsonSchemaInClasspath("schemas/organization-response.json"))
            .extract()
            .path("id");

    String orgToken =
        given()
            .spec(specs.bearerJson(initialToken))
            .body(Map.of())
            .when()
            .post("/api/organizations/{id}/switch", orgId)
            .then()
            .statusCode(200)
            .time(lessThan(maxMs))
            .body("organizationId", equalTo(orgId))
            .extract()
            .path("accessToken");

    return new SessionContext(email, password, userId, orgId, orgToken, refreshCookie);
  }
}
