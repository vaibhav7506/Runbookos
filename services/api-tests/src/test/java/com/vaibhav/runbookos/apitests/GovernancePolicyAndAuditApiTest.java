package com.vaibhav.runbookos.apitests;

import static io.restassured.RestAssured.given;
import static io.restassured.module.jsv.JsonSchemaValidator.matchesJsonSchemaInClasspath;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.greaterThan;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.lessThan;
import static org.hamcrest.Matchers.not;

import com.vaibhav.runbookos.apitests.support.ApiTestConfig;
import com.vaibhav.runbookos.apitests.support.RequestSpecFactory;
import com.vaibhav.runbookos.apitests.support.TenantSessionFixture;
import com.vaibhav.runbookos.apitests.support.TenantSessionFixture.SessionContext;
import io.restassured.response.Response;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("live-api")
class GovernancePolicyAndAuditApiTest {

  private static RequestSpecFactory specs;
  private static SessionContext tenant;

  @BeforeAll
  static void setUpTenant() {
    specs = new RequestSpecFactory(ApiTestConfig.load());
    tenant = TenantSessionFixture.createDemoTenant(specs, "governance");
  }

  @Test
  void enforcesRunbookVersioningPolicyPreviewPublishImmutabilityAndRuleInvariants() {
    long maxMs = specs.config().maxResponseMs();

    // Create draft runbook
    Response created =
        given()
            .spec(specs.bearerJson(tenant.accessToken()))
            .body(
                Map.of(
                    "name",
                    "REST Assured Runbook " + UUID.randomUUID().toString().substring(0, 6),
                    "description",
                    "Automated governance verification runbook"))
            .when()
            .post("/api/runbooks")
            .then()
            .statusCode(201)
            .time(lessThan(maxMs))
            .body("selectedVersion.status", equalTo("DRAFT"))
            .body(matchesJsonSchemaInClasspath("schemas/runbook-detail.json"))
            .extract()
            .response();

    String runbookId = created.path("runbook.id");
    String versionId = created.path("selectedVersion.id");

    // Step set containing HIGH_RISK in Demo Mode previews as DENY and blocks publish
    Map<String, Object> readOnlyStep =
        Map.ofEntries(
            Map.entry("stepKey", "inspect-health"),
            Map.entry("name", "Inspect service health"),
            Map.entry("description", "Read-only probe"),
            Map.entry("sequenceNumber", 1),
            Map.entry("stepType", "HTTP_REQUEST"),
            Map.entry("riskClassification", "READ_ONLY"),
            Map.entry("requiredRole", "RESPONDER"),
            Map.entry("timeoutSeconds", 30),
            Map.entry("maxRetries", 1),
            Map.entry("rollbackInformation", ""),
            Map.entry("allowedEnvironments", List.of("DEVELOPMENT", "STAGING")),
            Map.entry("configuration", Map.of("method", "GET")));

    Map<String, Object> reversibleStep =
        Map.ofEntries(
            Map.entry("stepKey", "toggle-feature"),
            Map.entry("name", "Toggle safe fallback"),
            Map.entry("description", "Reversible mitigation"),
            Map.entry("sequenceNumber", 2),
            Map.entry("stepType", "N8N_WORKFLOW"),
            Map.entry("riskClassification", "REVERSIBLE"),
            Map.entry("requiredRole", "RESPONDER"),
            Map.entry("timeoutSeconds", 60),
            Map.entry("maxRetries", 1),
            Map.entry("rollbackInformation", "Restore previous toggle value"),
            Map.entry("allowedEnvironments", List.of("DEVELOPMENT", "STAGING")),
            Map.entry("configuration", Map.of("simulated", true)));

    Map<String, Object> highRiskStep =
        Map.ofEntries(
            Map.entry("stepKey", "drop-cache-cluster"),
            Map.entry("name", "Flush global cluster"),
            Map.entry("description", "High risk operation"),
            Map.entry("sequenceNumber", 3),
            Map.entry("stepType", "MANUAL_TASK"),
            Map.entry("riskClassification", "HIGH_RISK"),
            Map.entry("requiredRole", "ADMIN"),
            Map.entry("timeoutSeconds", 60),
            Map.entry("maxRetries", 0),
            Map.entry("rollbackInformation", "Warm caches manually"),
            Map.entry("allowedEnvironments", List.of("DEVELOPMENT")),
            Map.entry("configuration", Map.of()));

    given()
        .spec(specs.bearerJson(tenant.accessToken()))
        .body(Map.of("steps", List.of(readOnlyStep, reversibleStep, highRiskStep)))
        .when()
        .put("/api/runbooks/{id}/versions/{vid}/steps", runbookId, versionId)
        .then()
        .statusCode(200)
        .body("steps.size()", equalTo(3));

    given()
        .spec(specs.bearerJson(tenant.accessToken()))
        .body(Map.of("environment", "DEVELOPMENT"))
        .when()
        .post("/api/runbooks/{id}/versions/{vid}/policy-preview", runbookId, versionId)
        .then()
        .statusCode(200)
        .body("find { it.stepKey == 'inspect-health' }.policy.decision", equalTo("ALLOW"))
        .body(
            "find { it.stepKey == 'toggle-feature' }.policy.decision", equalTo("REQUIRE_APPROVAL"))
        .body("find { it.stepKey == 'drop-cache-cluster' }.policy.decision", equalTo("DENY"));

    given()
        .spec(specs.bearerJson(tenant.accessToken()))
        .body(Map.of("environment", "DEVELOPMENT"))
        .when()
        .post("/api/runbooks/{id}/versions/{vid}/publish", runbookId, versionId)
        .then()
        .statusCode(409)
        .body("code", equalTo("POLICY_PREVIEW_DENIED"));

    // Replace with Demo-safe steps, publish cleanly, and confirm published version is immutable
    given()
        .spec(specs.bearerJson(tenant.accessToken()))
        .body(Map.of("steps", List.of(readOnlyStep, reversibleStep)))
        .when()
        .put("/api/runbooks/{id}/versions/{vid}/steps", runbookId, versionId)
        .then()
        .statusCode(200);

    given()
        .spec(specs.bearerJson(tenant.accessToken()))
        .body(Map.of("environment", "DEVELOPMENT"))
        .when()
        .post("/api/runbooks/{id}/versions/{vid}/publish", runbookId, versionId)
        .then()
        .statusCode(200)
        .body("selectedVersion.status", equalTo("PUBLISHED"))
        .body(matchesJsonSchemaInClasspath("schemas/runbook-detail.json"));

    given()
        .spec(specs.bearerJson(tenant.accessToken()))
        .body(Map.of("steps", List.of(readOnlyStep)))
        .when()
        .put("/api/runbooks/{id}/versions/{vid}/steps", runbookId, versionId)
        .then()
        .statusCode(409);

    // Policy safety invariants: cannot weaken PROHIBITED or HIGH_RISK rules
    String policyId =
        given()
            .spec(specs.bearerJson(tenant.accessToken()))
            .when()
            .get("/api/policies")
            .then()
            .statusCode(200)
            .extract()
            .path("[0].id");

    given()
        .spec(specs.bearerJson(tenant.accessToken()))
        .body(
            Map.of(
                "decision",
                "ALLOW",
                "requiredApprovals",
                0,
                "approverRoles",
                List.of("OWNER"),
                "typedConfirmationRequired",
                false,
                "expirationMinutes",
                15))
        .when()
        .put("/api/policies/{policyId}/rules/PROHIBITED", policyId)
        .then()
        .statusCode(409)
        .body("code", equalTo("PROHIBITED_POLICY_IMMUTABLE"));

    given()
        .spec(specs.bearerJson(tenant.accessToken()))
        .body(
            Map.of(
                "decision",
                "REQUIRE_ELEVATED_APPROVAL",
                "requiredApprovals",
                1,
                "approverRoles",
                List.of("OWNER", "ADMIN"),
                "typedConfirmationRequired",
                false,
                "expirationMinutes",
                15))
        .when()
        .put("/api/policies/{policyId}/rules/HIGH_RISK", policyId)
        .then()
        .statusCode(409)
        .body("code", equalTo("HIGH_RISK_POLICY_TOO_WEAK"));
  }

  @Test
  void authorizesApprovalsSupportsSignedInternalCallbackAndProtectsIntegrationsSecrets() {
    long maxMs = specs.config().maxResponseMs();

    // READ_ONLY auto-allows
    given()
        .spec(specs.bearerJson(tenant.accessToken()))
        .body(
            Map.of(
                "stepKey", "read-logs",
                "actionName", "Inspect edge logs",
                "environment", "DEVELOPMENT",
                "riskClassification", "READ_ONLY",
                "requiredRole", "RESPONDER"))
        .when()
        .post("/api/approvals/authorize")
        .then()
        .statusCode(201)
        .time(lessThan(maxMs))
        .body("executable", equalTo(true))
        .body("policy.decision", equalTo("ALLOW"))
        .body(matchesJsonSchemaInClasspath("schemas/authorization-result.json"));

    // REVERSIBLE creates pending approval, human decision approves, duplicate decision returns 409
    String approvalId =
        given()
            .spec(specs.bearerJson(tenant.accessToken()))
            .body(
                Map.of(
                    "stepKey", "rollback-deploy",
                    "actionName", "Simulate rollback",
                    "environment", "DEVELOPMENT",
                    "riskClassification", "REVERSIBLE",
                    "requiredRole", "RESPONDER"))
            .when()
            .post("/api/approvals/authorize")
            .then()
            .statusCode(201)
            .body("executable", equalTo(false))
            .body("policy.decision", equalTo("REQUIRE_APPROVAL"))
            .body("approval.status", equalTo("PENDING"))
            .extract()
            .path("approval.id");

    given()
        .spec(specs.bearerJson(tenant.accessToken()))
        .body(Map.of("decision", "APPROVE", "reason", "Verified safe demo rollback"))
        .when()
        .post("/api/approvals/{id}/decisions", approvalId)
        .then()
        .statusCode(200)
        .time(lessThan(maxMs))
        .body("status", equalTo("APPROVED"))
        .body(matchesJsonSchemaInClasspath("schemas/approval-view.json"));

    given()
        .spec(specs.bearerJson(tenant.accessToken()))
        .body(Map.of("decision", "APPROVE", "reason", "Duplicate vote"))
        .when()
        .post("/api/approvals/{id}/decisions", approvalId)
        .then()
        .statusCode(409)
        .body("code", equalTo("APPROVAL_ALREADY_DECIDED"));

    // Signed internal workflow callback decides another approval and rejects nonce replay
    String callbackApprovalId =
        given()
            .spec(specs.bearerJson(tenant.accessToken()))
            .body(
                Map.of(
                    "stepKey", "notify-slack-approval",
                    "actionName", "Approve fallback config",
                    "environment", "DEVELOPMENT",
                    "riskClassification", "REVERSIBLE",
                    "requiredRole", "RESPONDER"))
            .when()
            .post("/api/approvals/authorize")
            .then()
            .statusCode(201)
            .extract()
            .path("approval.id");

    String cbTimestamp = Long.toString(Instant.now().getEpochSecond());
    String cbNonce = "cb-" + UUID.randomUUID();
    String cbBody =
        String.format(
            "{\"organizationId\":\"%s\",\"approvalId\":\"%s\",\"approverUserId\":\"%s\",\"decision\":\"APPROVE\",\"reason\":\"Approved via signed internal callback\"}",
            tenant.organizationId(), callbackApprovalId, tenant.userId());

    given()
        .spec(specs.signedInternalCallback(cbNonce, cbTimestamp, cbBody))
        .when()
        .post("/api/internal/workflows/approvals/decisions")
        .then()
        .statusCode(200)
        .time(lessThan(maxMs))
        .body("status", equalTo("APPROVED"))
        .body(matchesJsonSchemaInClasspath("schemas/approval-view.json"));

    given()
        .spec(specs.signedInternalCallback(cbNonce, cbTimestamp, cbBody))
        .when()
        .post("/api/internal/workflows/approvals/decisions")
        .then()
        .statusCode(401)
        .body("code", equalTo("APPROVAL_CALLBACK_REPLAY"));

    // Integration secret write-only guarantee & CRUD lifecycle
    String secretToken = "ghp_superSecretTokenValueNeverReturned12345";
    Response integrationRes =
        given()
            .spec(specs.bearerJson(tenant.accessToken()))
            .body(
                Map.of(
                    "kind",
                    "GITHUB",
                    "name",
                    "Demo GitHub " + UUID.randomUUID().toString().substring(0, 6),
                    "environment",
                    "DEVELOPMENT",
                    "config",
                    Map.of("demo", true, "repository", "acme/checkout"),
                    "secret",
                    secretToken))
            .when()
            .post("/api/integrations")
            .then()
            .statusCode(201)
            .time(lessThan(maxMs))
            .body("credentials.size()", equalTo(1))
            .body(matchesJsonSchemaInClasspath("schemas/integration-view.json"))
            .extract()
            .response();

    assertThat(integrationRes.asString()).doesNotContain(secretToken);
    String integrationId = integrationRes.path("id");

    given()
        .spec(specs.bearerJson(tenant.accessToken()))
        .when()
        .post("/api/integrations/{id}/validate", integrationId)
        .then()
        .statusCode(200)
        .body("status", equalTo("CONNECTED"));

    given()
        .spec(specs.bearerJson(tenant.accessToken()))
        .when()
        .get("/api/integrations/{id}/usage", integrationId)
        .then()
        .statusCode(200)
        .body("operation", hasItem("VALIDATE"));

    given()
        .spec(specs.bearerJson(tenant.accessToken()))
        .when()
        .delete("/api/integrations/{id}", integrationId)
        .then()
        .statusCode(204);

    // Audit trail & operations overview validate schemas and hash integrity format
    given()
        .spec(specs.bearerJson(tenant.accessToken()))
        .when()
        .get("/api/audit")
        .then()
        .statusCode(200)
        .time(lessThan(maxMs))
        .body("totalItems", greaterThan(0))
        .body("items[0].integrityHash", not(equalTo("")))
        .body(matchesJsonSchemaInClasspath("schemas/audit-page.json"));

    given()
        .spec(specs.bearerJson(tenant.accessToken()))
        .when()
        .get("/api/operations/overview")
        .then()
        .statusCode(200)
        .time(lessThan(maxMs))
        .body(matchesJsonSchemaInClasspath("schemas/operations-overview.json"));
  }
}
