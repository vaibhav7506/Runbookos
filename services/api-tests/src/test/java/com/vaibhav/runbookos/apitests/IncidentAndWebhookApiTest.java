package com.vaibhav.runbookos.apitests;

import static io.restassured.RestAssured.given;
import static io.restassured.module.jsv.JsonSchemaValidator.matchesJsonSchemaInClasspath;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.emptyOrNullString;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.greaterThanOrEqualTo;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.lessThan;
import static org.hamcrest.Matchers.not;

import com.vaibhav.runbookos.apitests.support.ApiTestConfig;
import com.vaibhav.runbookos.apitests.support.RequestSpecFactory;
import com.vaibhav.runbookos.apitests.support.TenantSessionFixture;
import com.vaibhav.runbookos.apitests.support.TenantSessionFixture.SessionContext;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("live-api")
class IncidentAndWebhookApiTest {

  private static RequestSpecFactory specs;
  private static SessionContext tenant;

  @BeforeAll
  static void setUpTenant() {
    specs = new RequestSpecFactory(ApiTestConfig.load());
    tenant = TenantSessionFixture.createDemoTenant(specs, "incidents");
  }

  @Test
  void verifiesHmacWebhooksDeduplicatesAndRejectsReplayOrTampering() {
    long maxMs = specs.config().maxResponseMs();
    String delivery1 = "del-" + UUID.randomUUID();
    String nonce1 = "nonce-" + UUID.randomUUID();
    String ts = Long.toString(Instant.now().getEpochSecond());
    String rawBody =
        """
        {"title":"Payment gateway timeout","service":"payments-api","severity":"SEV2","errorType":"GatewayTimeout"}
        """
            .trim();

    // Valid signed webhook creates incident with signalCount=1
    String incidentId =
        given()
            .spec(specs.signedWebhook(delivery1, nonce1, ts, rawBody))
            .when()
            .post("/api/webhooks/{orgId}/custom", tenant.organizationId())
            .then()
            .statusCode(200)
            .time(lessThan(maxMs))
            .body("status", equalTo("DETECTED"))
            .body("signalCount", equalTo(1))
            .body(matchesJsonSchemaInClasspath("schemas/webhook-response.json"))
            .extract()
            .path("incidentId");

    // Duplicate delivery ID is idempotent
    given()
        .spec(specs.signedWebhook(delivery1, "nonce-" + UUID.randomUUID(), ts, rawBody))
        .when()
        .post("/api/webhooks/{orgId}/custom", tenant.organizationId())
        .then()
        .statusCode(200)
        .time(lessThan(maxMs))
        .body("incidentId", equalTo(incidentId))
        .body("signalCount", equalTo(1));

    // New delivery ID + matching fingerprint groups into the same open incident (signalCount=2)
    given()
        .spec(
            specs.signedWebhook(
                "del-" + UUID.randomUUID(), "nonce-" + UUID.randomUUID(), ts, rawBody))
        .when()
        .post("/api/webhooks/{orgId}/custom", tenant.organizationId())
        .then()
        .statusCode(200)
        .time(lessThan(maxMs))
        .body("incidentId", equalTo(incidentId))
        .body("signalCount", equalTo(2));

    // Reusing an already-seen nonce with a new delivery ID is rejected as replay
    given()
        .spec(specs.signedWebhook("del-" + UUID.randomUUID(), nonce1, ts, rawBody))
        .when()
        .post("/api/webhooks/{orgId}/custom", tenant.organizationId())
        .then()
        .statusCode(401)
        .body("code", equalTo("WEBHOOK_REPLAY_DETECTED"))
        .body(matchesJsonSchemaInClasspath("schemas/error-response.json"));

    // Tampered HMAC signature is rejected
    given()
        .spec(specs.anonymousJson())
        .header("X-Delivery-ID", "del-" + UUID.randomUUID())
        .header("X-Webhook-Nonce", "nonce-" + UUID.randomUUID())
        .header("X-Webhook-Timestamp", ts)
        .header("X-Webhook-Signature", "sha256=" + "0".repeat(64))
        .body(rawBody)
        .when()
        .post("/api/webhooks/{orgId}/sentry", tenant.organizationId())
        .then()
        .statusCode(401)
        .body("code", equalTo("INVALID_WEBHOOK_SIGNATURE"))
        .body(matchesJsonSchemaInClasspath("schemas/error-response.json"));

    // Stale timestamp (>5 min) is rejected
    String staleTs = Long.toString(Instant.now().minusSeconds(600).getEpochSecond());
    given()
        .spec(
            specs.signedWebhook(
                "del-" + UUID.randomUUID(), "nonce-" + UUID.randomUUID(), staleTs, rawBody))
        .when()
        .post("/api/webhooks/{orgId}/custom", tenant.organizationId())
        .then()
        .statusCode(401)
        .body("code", equalTo("WEBHOOK_TIMESTAMP_INVALID"));

    // Unsupported webhook source is rejected cleanly
    given()
        .spec(
            specs.signedWebhook(
                "del-" + UUID.randomUUID(), "nonce-" + UUID.randomUUID(), ts, rawBody))
        .when()
        .post("/api/webhooks/{orgId}/unsupported", tenant.organizationId())
        .then()
        .statusCode(409)
        .body("code", equalTo("UNSUPPORTED_WEBHOOK_SOURCE"));
  }

  @Test
  void executesFullIncidentLifecycleGroundedAnalysisAndPostmortem() {
    long maxMs = specs.config().maxResponseMs();

    // Launch deterministic demo incident
    String incidentId =
        given()
            .spec(specs.bearerJson(tenant.accessToken()))
            .when()
            .post("/api/incidents/demo")
            .then()
            .statusCode(201)
            .time(lessThan(maxMs))
            .body("title", equalTo("Checkout error rate increased"))
            .body("severity", equalTo("SEV2"))
            .body(matchesJsonSchemaInClasspath("schemas/incident-view.json"))
            .extract()
            .path("id");

    // Search/filter inbox matches schema
    given()
        .spec(specs.bearerJson(tenant.accessToken()))
        .queryParam("q", "Checkout")
        .queryParam("severity", "SEV2")
        .when()
        .get("/api/incidents")
        .then()
        .statusCode(200)
        .time(lessThan(maxMs))
        .body("items.id", hasItem(incidentId))
        .body(matchesJsonSchemaInClasspath("schemas/incident-page.json"));

    // Add valid comment and verify negative blank comment
    given()
        .spec(specs.bearerJson(tenant.accessToken()))
        .body(Map.of("body", "Verified latency spike via REST Assured test suite."))
        .when()
        .post("/api/incidents/{id}/comments", incidentId)
        .then()
        .statusCode(201)
        .time(lessThan(maxMs))
        .body("body", equalTo("Verified latency spike via REST Assured test suite."));

    given()
        .spec(specs.bearerJson(tenant.accessToken()))
        .body(Map.of("body", ""))
        .when()
        .post("/api/incidents/{id}/comments", incidentId)
        .then()
        .statusCode(400)
        .body("code", equalTo("VALIDATION_ERROR"));

    // Detail view validates schema
    given()
        .spec(specs.bearerJson(tenant.accessToken()))
        .when()
        .get("/api/incidents/{id}", incidentId)
        .then()
        .statusCode(200)
        .time(lessThan(maxMs))
        .body("evidence.size()", greaterThanOrEqualTo(2))
        .body("comments.size()", greaterThanOrEqualTo(1))
        .body(matchesJsonSchemaInClasspath("schemas/incident-detail.json"));

    // Generate evidence-grounded Demo AI analysis (and verify redaction / quality metrics)
    given()
        .spec(specs.bearerJson(tenant.accessToken()))
        .when()
        .post("/api/incidents/{id}/analyses", incidentId)
        .then()
        .statusCode(201)
        .time(lessThan(maxMs))
        .body("provider", equalTo("DEMO"))
        .body("quality.valid", equalTo(true))
        .body("quality.secretRedactions", greaterThanOrEqualTo(1))
        .body("output.summary", not(emptyOrNullString()))
        .body(matchesJsonSchemaInClasspath("schemas/analysis-view.json"));

    // Negative state-machine check: cannot jump directly DETECTED -> RESOLVED
    given()
        .spec(specs.bearerJson(tenant.accessToken()))
        .body(Map.of("status", "RESOLVED"))
        .when()
        .post("/api/incidents/{id}/transitions", incidentId)
        .then()
        .statusCode(409)
        .body("code", equalTo("INVALID_INCIDENT_TRANSITION"))
        .body(matchesJsonSchemaInClasspath("schemas/error-response.json"));

    // Postmortem must fail before incident is RESOLVED
    given()
        .spec(specs.bearerJson(tenant.accessToken()))
        .when()
        .post("/api/incidents/{id}/postmortem", incidentId)
        .then()
        .statusCode(409)
        .body("code", equalTo("INCIDENT_NOT_RESOLVED"));

    given()
        .spec(specs.bearerJson(tenant.accessToken()))
        .when()
        .get("/api/incidents/{id}/postmortem", incidentId)
        .then()
        .statusCode(204);

    // Valid transition sequence -> RESOLVED
    for (String nextStatus :
        List.of(
            "TRIAGED",
            "INVESTIGATING",
            "AWAITING_APPROVAL",
            "MITIGATING",
            "MONITORING",
            "RESOLVED")) {
      given()
          .spec(specs.bearerJson(tenant.accessToken()))
          .body(Map.of("status", nextStatus))
          .when()
          .post("/api/incidents/{id}/transitions", incidentId)
          .then()
          .statusCode(200)
          .body("status", equalTo(nextStatus));
    }

    // Postmortem creation & retrieval after resolution
    given()
        .spec(specs.bearerJson(tenant.accessToken()))
        .when()
        .post("/api/incidents/{id}/postmortem", incidentId)
        .then()
        .statusCode(201)
        .time(lessThan(maxMs))
        .body("title", containsString("Checkout error rate increased"))
        .body(matchesJsonSchemaInClasspath("schemas/postmortem-view.json"));

    given()
        .spec(specs.bearerJson(tenant.accessToken()))
        .when()
        .get("/api/incidents/{id}/postmortem", incidentId)
        .then()
        .statusCode(200)
        .body(matchesJsonSchemaInClasspath("schemas/postmortem-view.json"));
  }
}
