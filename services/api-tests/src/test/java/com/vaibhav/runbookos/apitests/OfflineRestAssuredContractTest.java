package com.vaibhav.runbookos.apitests;

import static com.github.tomakehurst.wiremock.client.WireMock.*;
import static io.restassured.RestAssured.given;
import static io.restassured.module.jsv.JsonSchemaValidator.matchesJsonSchemaInClasspath;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.lessThan;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.client.WireMock;
import com.vaibhav.runbookos.apitests.support.ApiTestConfig;
import com.vaibhav.runbookos.apitests.support.HmacTestSigner;
import com.vaibhav.runbookos.apitests.support.RequestSpecFactory;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

class OfflineRestAssuredContractTest {

  private static WireMockServer server;
  private static RequestSpecFactory specs;

  @BeforeAll
  static void startMockBoundary() {
    server = new WireMockServer(0);
    server.start();
    specs =
        new RequestSpecFactory(
            new ApiTestConfig(server.baseUrl(), ApiTestConfig.DEFAULT_HMAC_SECRET, 2000L));
  }

  @AfterAll
  static void stopMockBoundary() {
    if (server != null) {
      server.stop();
    }
  }

  @Test
  void healthContractValidatesSchemaHeadersAndLatency() {
    server.stubFor(
        get(urlEqualTo("/api/health"))
            .willReturn(
                aResponse()
                    .withStatus(200)
                    .withHeader("Content-Type", "application/json")
                    .withHeader("X-Correlation-ID", "corr-123")
                    .withBody(
                        """
                        {
                          "status": "UP",
                          "timestamp": "2026-12-14T07:00:00Z",
                          "uptime": "0h 1m 5s",
                          "components": {
                            "postgresql": {"status": "UP", "message": "Connected", "error": null},
                            "redis": {"status": "UP", "message": "Connected (PONG: PONG)", "error": null},
                            "n8n": {"status": "UP", "message": "Reachable", "error": null}
                          }
                        }
                        """)));

    given()
        .spec(specs.anonymousJson())
        .when()
        .get("/api/health")
        .then()
        .statusCode(200)
        .time(lessThan(specs.config().maxResponseMs()))
        .header("X-Correlation-ID", equalTo("corr-123"))
        .body("status", equalTo("UP"))
        .body(matchesJsonSchemaInClasspath("schemas/health-response.json"));
  }

  @Test
  void signedWebhookRequestSendsExactHmacHeaderAndMatchesSchema() {
    UUID orgId = UUID.randomUUID();
    String deliveryId = "del-" + UUID.randomUUID();
    String nonce = "nonce-" + UUID.randomUUID();
    String timestamp = Long.toString(Instant.now().getEpochSecond());
    String rawBody = "{\"title\":\"Checkout latency spike\",\"service\":\"checkout-api\"}";
    String expectedHeader = "sha256=" + specs.signer().sign(timestamp, nonce, rawBody);

    server.stubFor(
        post(urlEqualTo("/api/webhooks/" + orgId + "/custom"))
            .withHeader("X-Delivery-ID", WireMock.equalTo(deliveryId))
            .withHeader("X-Webhook-Nonce", WireMock.equalTo(nonce))
            .withHeader("X-Webhook-Timestamp", WireMock.equalTo(timestamp))
            .withHeader("X-Webhook-Signature", WireMock.equalTo(expectedHeader))
            .willReturn(
                okJson(
                    """
                    {
                      "incidentId": "11111111-1111-1111-1111-111111111111",
                      "status": "DETECTED",
                      "signalCount": 1
                    }
                    """)));

    given()
        .spec(specs.signedWebhook(deliveryId, nonce, timestamp, rawBody))
        .when()
        .post("/api/webhooks/{orgId}/custom", orgId)
        .then()
        .statusCode(200)
        .time(lessThan(specs.config().maxResponseMs()))
        .body("status", equalTo("DETECTED"))
        .body("signalCount", equalTo(1))
        .body(matchesJsonSchemaInClasspath("schemas/webhook-response.json"));
  }

  @Test
  void negativeErrorResponseMatchesContractSchema() {
    server.stubFor(
        post(urlEqualTo("/api/auth/signup"))
            .willReturn(
                aResponse()
                    .withStatus(400)
                    .withHeader("Content-Type", "application/json")
                    .withBody(
                        """
                        {
                          "code": "VALIDATION_ERROR",
                          "message": "Request validation failed",
                          "status": 400,
                          "correlationId": "corr-400",
                          "timestamp": "2026-12-14T07:00:00Z",
                          "validationErrors": [
                            {
                              "field": "password",
                              "message": "Password must be between 12 and 128 characters",
                              "rejectedValue": "short"
                            }
                          ]
                        }
                        """)));

    given()
        .spec(specs.anonymousJson())
        .body("{\"email\":\"bad@example.com\",\"password\":\"short\",\"displayName\":\"QA\"}")
        .when()
        .post("/api/auth/signup")
        .then()
        .statusCode(400)
        .time(lessThan(specs.config().maxResponseMs()))
        .body("code", equalTo("VALIDATION_ERROR"))
        .body(matchesJsonSchemaInClasspath("schemas/error-response.json"));
  }

  @Test
  void hmacSignerRejectsShortSecretsAndBundlesValidSchemas() {
    assertThatThrownBy(() -> new HmacTestSigner("too-short"))
        .isInstanceOf(IllegalArgumentException.class);

    List<String> schemas =
        List.of(
            "schemas/approval-view.json",
            "schemas/analysis-view.json",
            "schemas/audit-page.json",
            "schemas/auth-response.json",
            "schemas/authorization-result.json",
            "schemas/current-user-response.json",
            "schemas/error-response.json",
            "schemas/health-response.json",
            "schemas/incident-detail.json",
            "schemas/incident-page.json",
            "schemas/incident-view.json",
            "schemas/integration-view.json",
            "schemas/operations-overview.json",
            "schemas/organization-response.json",
            "schemas/postmortem-view.json",
            "schemas/runbook-detail.json",
            "schemas/webhook-response.json");
    for (String path : schemas) {
      assertThat(getClass().getClassLoader().getResource(path))
          .as("Schema resource %s should exist", path)
          .isNotNull();
    }
  }
}
