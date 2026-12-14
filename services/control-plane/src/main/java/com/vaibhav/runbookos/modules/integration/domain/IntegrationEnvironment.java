package com.vaibhav.runbookos.modules.integration.domain;

/**
 * Deployment environment an integration targets. The policy engine treats PRODUCTION as the
 * strictest tier when classifying action risk.
 */
public enum IntegrationEnvironment {
  DEVELOPMENT,
  STAGING,
  PRODUCTION
}
