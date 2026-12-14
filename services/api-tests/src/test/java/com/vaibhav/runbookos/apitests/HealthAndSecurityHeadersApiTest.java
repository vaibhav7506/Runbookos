package com.vaibhav.runbookos.apitests;

import static io.restassured.RestAssured.given;
import static io.restassured.module.jsv.JsonSchemaValidator.matchesJsonSchemaInClasspath;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.lessThan;
import static org.hamcrest.Matchers.notNullValue;

import com.vaibhav.runbookos.apitests.support.ApiTestConfig;
import com.vaibhav.runbookos.apitests.support.RequestSpecFactory;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("live-api")
class HealthAndSecurityHeadersApiTest {

  private static RequestSpecFactory specs;

  @BeforeAll
  static void setUp() {
    specs = new RequestSpecFactory(ApiTestConfig.load());
  }

  @Test
  void healthEndpointValidatesDependenciesSecurityHeadersAndLatency() {
    given()
        .spec(specs.anonymousJson())
        .when()
        .get("/api/health")
        .then()
        .statusCode(200)
        .time(lessThan(specs.config().maxResponseMs()))
        .header("X-Correlation-ID", notNullValue())
        .header("X-Content-Type-Options", equalTo("nosniff"))
        .header("Referrer-Policy", equalTo("no-referrer"))
        .header("Cache-Control", containsString("no-store"))
        .body("status", equalTo("UP"))
        .body("components.postgresql.status", equalTo("UP"))
        .body("components.redis.status", equalTo("UP"))
        .body("components.n8n.status", equalTo("UP"))
        .body(matchesJsonSchemaInClasspath("schemas/health-response.json"));
  }

  @Test
  void openApiSpecificationIsPublishedWithinLatencyBudget() {
    given()
        .spec(specs.anonymousJson())
        .when()
        .get("/api/v3/api-docs")
        .then()
        .statusCode(200)
        .time(lessThan(specs.config().maxResponseMs()))
        .body("info.title", equalTo("RunbookOS Control Plane"));
  }

  @Test
  void rejectsUnsupportedContentTypeOnPostBoundary() {
    given()
        .baseUri(specs.config().baseUrl())
        .contentType("text/plain")
        .body("not-json")
        .when()
        .post("/api/auth/login")
        .then()
        .statusCode(415)
        .time(lessThan(specs.config().maxResponseMs()))
        .body("code", equalTo("UNSUPPORTED_CONTENT_TYPE"))
        .body(matchesJsonSchemaInClasspath("schemas/error-response.json"));
  }
}
