package com.vaibhav.runbookos.modules.workflow.domain;

public enum OutboxStatus {
  PENDING,
  PROCESSING,
  DELIVERED,
  DEAD
}
