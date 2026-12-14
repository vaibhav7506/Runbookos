package com.vaibhav.runbookos.modules.integration.domain;

/** External system an integration connects to. */
public enum IntegrationKind {
  GITHUB,
  SENTRY,
  SLACK,
  EMAIL,
  JIRA,
  CUSTOM_WEBHOOK,
  HTTP_HEALTHCHECK
}
