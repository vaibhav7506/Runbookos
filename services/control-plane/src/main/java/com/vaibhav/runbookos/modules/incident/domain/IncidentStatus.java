package com.vaibhav.runbookos.modules.incident.domain;

public enum IncidentStatus {
  DETECTED,
  TRIAGED,
  INVESTIGATING,
  AWAITING_APPROVAL,
  MITIGATING,
  MONITORING,
  RESOLVED,
  CLOSED,
  CANCELLED
}
