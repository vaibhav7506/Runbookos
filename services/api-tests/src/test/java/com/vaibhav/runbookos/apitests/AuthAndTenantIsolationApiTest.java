package com.vaibhav.runbookos.apitests;

import static io.restassured.RestAssured.given;
import static io.restassured.module.jsv.JsonSchemaValidator.matchesJsonSchemaInClasspath;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.lessThan;

import com.vaibhav.runbookos.apitests.support.ApiTestConfig;
import com.vaibhav.runbookos.apitests.support.RequestSpecFactory;
import com.vaibhav.runbookos.apitests.support.TenantSessionFixture;
import com.vaibhav.runbookos.apitests.support.TenantSessionFixture.SessionContext;
import io.restassured.response.Response;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("live-api")
class AuthAndTenantIsolationApiTest {

  private static RequestSpecFactory specs;
  private static SessionContext tenantA;
  private static SessionContext tenantB;

  @BeforeAll
  static void setUpTenants() {
    specs = new RequestSpecFactory(ApiTestConfig.load());
    tenantA = TenantSessionFixture.createDemoTenant(specs, "tenant-a");
    tenantB = TenantSessionFixture.createDemoTenant(specs, "tenant-b");
  }

  @Test
  void rejectsInvalidSignupPayloadsAndDuplicateEmailsWithErrorSchema() {
    long maxMs = specs.config().maxResponseMs();

    given()
        .spec(specs.anonymousJson())
        .body(Map.of("email", "not-an-email", "password", "short", "displayName", "QA"))
        .when()
        .post("/api/auth/signup")
        .then()
        .statusCode(400)
        .time(lessThan(maxMs))
        .body("code", equalTo("VALIDATION_ERROR"))
        .body("validationErrors.field", hasItem("password"))
        .body(matchesJsonSchemaInClasspath("schemas/error-response.json"));

    given()
        .spec(specs.anonymousJson())
        .body(
            Map.of(
                "email", tenantA.email(),
                "password", tenantA.password(),
                "displayName", "Duplicate"))
        .when()
        .post("/api/auth/signup")
        .then()
        .statusCode(409)
        .time(lessThan(maxMs))
        .body("code", equalTo("EMAIL_ALREADY_REGISTERED"))
        .body(matchesJsonSchemaInClasspath("schemas/error-response.json"));
  }

  @Test
  void enforcesAuthenticationAndJwtValidationAcrossProtectedRoutes() {
    long maxMs = specs.config().maxResponseMs();

    given()
        .spec(specs.anonymousJson())
        .when()
        .get("/api/incidents")
        .then()
        .statusCode(401)
        .time(lessThan(maxMs))
        .body("code", equalTo("UNAUTHORIZED"))
        .body(matchesJsonSchemaInClasspath("schemas/error-response.json"));

    given()
        .spec(specs.bearerJson(tenantA.accessToken() + "tampered"))
        .when()
        .get("/api/auth/me")
        .then()
        .statusCode(401)
        .time(lessThan(maxMs));

    given()
        .spec(specs.anonymousJson())
        .body(Map.of("email", tenantA.email(), "password", "WrongPassword123!"))
        .when()
        .post("/api/auth/login")
        .then()
        .statusCode(401)
        .time(lessThan(maxMs))
        .body(matchesJsonSchemaInClasspath("schemas/error-response.json"));

    given()
        .spec(specs.bearerJson(tenantA.accessToken()))
        .when()
        .get("/api/auth/me")
        .then()
        .statusCode(200)
        .time(lessThan(maxMs))
        .body("selectedOrganizationId", equalTo(tenantA.organizationId()))
        .body(matchesJsonSchemaInClasspath("schemas/current-user-response.json"));
  }

  @Test
  void rotatesRefreshTokensAndRevokesOnLogoutAndBlocksTenantCrossover() {
    long maxMs = specs.config().maxResponseMs();

    // User without selected organization cannot call org-scoped endpoints
    Response isolatedLogin =
        given()
            .spec(specs.anonymousJson())
            .body(
                Map.of(
                    "email", "noorg-" + UUID.randomUUID() + "@runbookos-test.example.com",
                    "password", "StrongPasswordWithoutOrg2026!",
                    "displayName", "No Org User"))
            .when()
            .post("/api/auth/signup")
            .then()
            .statusCode(200)
            .extract()
            .response();

    String noOrgToken = isolatedLogin.path("accessToken");
    String refreshCookie = isolatedLogin.getCookie("runbookos_refresh");
    assertThat(refreshCookie).isNotBlank();

    given()
        .spec(specs.bearerJson(noOrgToken))
        .when()
        .get("/api/incidents")
        .then()
        .statusCode(403)
        .body("code", equalTo("ACCESS_DENIED"));

    // Rotate refresh cookie
    Response rotated =
        given()
            .spec(specs.anonymousJson())
            .cookie("runbookos_refresh", refreshCookie)
            .body(Map.of())
            .when()
            .post("/api/auth/refresh")
            .then()
            .statusCode(200)
            .time(lessThan(maxMs))
            .body(matchesJsonSchemaInClasspath("schemas/auth-response.json"))
            .extract()
            .response();

    String rotatedCookie = rotated.getCookie("runbookos_refresh");
    String rotatedAccessToken = rotated.path("accessToken");
    assertThat(rotatedCookie).isNotBlank().isNotEqualTo(refreshCookie);

    // Replaying the superseded cookie must be rejected
    given()
        .spec(specs.anonymousJson())
        .cookie("runbookos_refresh", refreshCookie)
        .body(Map.of())
        .when()
        .post("/api/auth/refresh")
        .then()
        .statusCode(401);

    // Logout with the active rotated session clears cookie and returns 204
    given()
        .spec(specs.bearerJson(rotatedAccessToken))
        .cookie("runbookos_refresh", rotatedCookie)
        .when()
        .post("/api/auth/logout")
        .then()
        .statusCode(204);

    // Cross-tenant isolation: Tenant B cannot switch into Tenant A or read Tenant A resources
    given()
        .spec(specs.bearerJson(tenantB.accessToken()))
        .body(Map.of())
        .when()
        .post("/api/organizations/{id}/switch", tenantA.organizationId())
        .then()
        .statusCode(403)
        .body("code", equalTo("ACCESS_DENIED"))
        .body(matchesJsonSchemaInClasspath("schemas/error-response.json"));

    String incidentInOrgA =
        given()
            .spec(specs.bearerJson(tenantA.accessToken()))
            .when()
            .post("/api/incidents/demo")
            .then()
            .statusCode(201)
            .extract()
            .path("id");

    given()
        .spec(specs.bearerJson(tenantB.accessToken()))
        .when()
        .get("/api/incidents/{id}", incidentInOrgA)
        .then()
        .statusCode(404)
        .body(matchesJsonSchemaInClasspath("schemas/error-response.json"));
  }
}
