# ADR-0001: Layered Modular Monolith Boundaries for the Control Plane

- **Status:** Accepted
- **Date:** 2026-12-15
- **Scope:** `services/control-plane` (`com.vaibhav.runbookos`)

## Context

Previously, `services/control-plane` used a flat package-by-feature layout (`analysis`, `approval`, `audit`, `execution`, `identity`, `incident`, `integration`, `operations`, `organization`, `policy`, `runbook`, `workflow`) alongside horizontal utility packages (`common`, `config`, `exception`, `security`).

That structure had several scaling and maintainability drawbacks as the platform grew to 163 main Java classes and 21 backend tests:

1. **Mixed layers inside domain packages:** REST controllers (`@RestController`), orchestration services (`@Service`), scheduled jobs, JPA entities (`@Entity`), Spring Data repositories, domain state machines, and external HTTP clients (`RemoteAiModelClient`, `OutboxProcessor`) all lived in the same Java package.
2. **Blurred cross-cutting vs. domain boundaries:**
   - `security/` mixed the identity domain's authentication endpoints and persistence (`AuthController`, `AuthService`, `RefreshSession`, `RefreshSessionRepository`) with cross-cutting security infrastructure (`JwtService`, `HmacSigner`, `SecurityConfig`, `SecretCipher`, `SafeHttpTargetValidator`).
   - `config/` mixed fail-fast startup configuration (`RunbookOsProperties`) with web filters, OpenAPI setup, Resilience4j bean wiring, and Micrometer AOP instrumentation (`PlatformMetricsAspect`).
3. **Reliance on flat-package visibility:** Package-private constructors and factories (such as `AuditEvent`, `IncidentPostmortem.create`, `IntegrationUsageEvent.create`, and `IntegrationCredentialService.revealForUse`) existed alongside public controllers in the same package, making intentional security boundaries harder to distinguish from incidental co-location.

At the same time, RunbookOS relies on single-database ACID transactions across domains (for example, committing an execution, its steps, an `OutboxEvent`, and a `REQUIRES_NEW` hash-chained `AuditEvent`), making premature microservice decomposition counterproductive.

## Decision

Refactor `services/control-plane` into a **Domain-Driven Layered Modular Monolith** without changing any runtime behavior, HTTP contracts, database schema, or top-level monorepo layout (`apps/web`, `services/api-tests`, `automation/n8n`, `infra`, `packages/api-client`, `docs`, `scripts`):

1. **Composition Root & Fail-Fast Config:**
   - Keep `ControlPlaneApplication` at the root package `com.vaibhav.runbookos` so Spring Boot component/entity/repository scanning and `@SpringBootTest` discovery span all modules uniformly.
   - Keep `RunbookOsProperties` in `com.vaibhav.runbookos.config` (`@Validated` configuration properties that fail startup if required secrets are missing).

2. **Cross-Cutting Primitives (`com.vaibhav.runbookos.shared`):**
   - `shared.kernel`: Core time abstraction (`TimeProvider`).
   - `shared.api`: System health endpoint (`HealthController`, `HealthResponse`).
   - `shared.errors`: `DomainException` hierarchy, `ErrorResponse`, and `GlobalExceptionHandler`.
   - `shared.infrastructure`: Technical plumbing split into `web/` (`CorrelationIdFilter`, `OpenApiConfig`, `WebConfig`), `observability/` (`PlatformMetricsAspect`), `resilience/` (`ResilienceConfig`), and `security/` (`AuthenticatedUser`, `HmacSigner`, `JwtAuthenticationFilter`, `JwtService`, `RequestSecurityFilter`, `SafeHttpTargetValidator`, `SecurityConfig`, `crypto/SecretCipher`).

3. **Vertical Domain Modules (`com.vaibhav.runbookos.modules.<domain>`):**
   Organize each bounded context (`analysis`, `approval`, `audit`, `execution`, `identity`, `incident`, `integration`, `operations`, `organization`, `policy`, `runbook`, `workflow`) into explicit inward-pointing layers:
   - `api/`: HTTP controllers and request/response entrypoints.
   - `application/`: Application services, use-case orchestration, scheduled jobs, and service-layer DTO views.
   - `domain/`: JPA entities, enums, domain value objects, state machines, domain validators/guards, domain port interfaces (e.g., `AiModelClient`), and repository interfaces.
   - `infrastructure/`: Outbound adapters and transport implementations (e.g., `DemoAiModelClient`, `RemoteAiModelClient`, `ExecutionEventStream`, `OutboxProcessor`).

4. **Mirrored Test Layout (`src/test/java/com/vaibhav/runbookos`):**
   - Keep full-stack Testcontainers tests (`ControlPlaneApplicationTests`, `OpenApiDocumentExportTest`) at the root package so existing Gradle test filters continue to work.
   - Mirror `modules.<domain>.<layer>` and `shared.<layer>` for unit and slice tests.

## Dependency & Security Rules

- **Inward Dependency Rule:** `api` and `infrastructure` depend on `application` and `domain`; `application` depends on `domain`; **`domain` never imports from `api`, `application`, or `infrastructure`**.
- **Secret Isolation:** `IntegrationCredentialService.revealForUse(...)` remains package-private inside `modules.integration.application`, ensuring `IntegrationController` (now in `modules.integration.api`) cannot compile-time access decrypted integration secrets.
- **Explicit Cross-Layer Visibility:** Domain factories/constructors invoked by `application` (`AuditEvent`, `IncidentPostmortem.create`, `IntegrationUsageEvent.create`) and policy/approval helpers tested from `application` (`PolicyEngine.evaluate`, `ApprovalService.validateDecisionEligibility`) are explicitly `public` rather than relying on flat-package co-location.

## Consequences

### Positive
- Clear separation of HTTP entrypoints, orchestration, pure/persistence domain logic, and outbound adapters within every module.
- Security and infrastructure plumbing (`shared.infrastructure.security`) is cleanly decoupled from `modules.identity` user/session domain logic.
- Each module's vertical slice is easier to navigate, reason about in code review, or extract into a separate service later if scale or team boundaries warrant it.

### Trade-offs & Follow-up Work
- **JPA in `domain/`:** JPA `@Entity` annotations and Spring Data `JpaRepository` interfaces currently remain in `modules.<domain>.domain` to avoid duplicating every entity and mapper for zero behavioral gain. If stricter persistence-ignorant domain models are needed later, repository interfaces can stay in `domain/` while JPA entities/adapters move to `infrastructure/`.
- **Cross-module read/infrastructure couplings remain explicit:**
  - `OperationsController` (`modules.operations.api`) reads repositories across several modules for the overview dashboard.
  - `PlatformMetricsAspect` (`shared.infrastructure.observability`) references module service pointcuts (`IncidentService`, `AiAnalysisService`, `IntegrationService`, `OutboxProcessor`).
  - `JwtService` and `AuthenticatedUser` (`shared.infrastructure.security`) reference `modules.identity.domain.Role`.
- **Mechanical Boundary Enforcement:** Unlike TypeScript barrel files (`index.ts`), Java packages do not restrict subpackage imports across modules at compile time. Adding an **ArchUnit** test suite in `services/control-plane` is recommended as a follow-up to enforce the `domain` inward rule and allowed cross-module dependencies in CI.
- **Build/Test Verification:** This refactor was verified statically across all 184 Java files (package-to-directory alignment, import resolution, case-sensitive unused/missing imports, Spotless/Google Java Format import ordering, domain dependency direction, and AOP/JPQL FQN updates). Full Gradle verification (`./gradlew spotlessCheck compileJava compileTestJava test`) must be run in CI or a Java 21 environment.
