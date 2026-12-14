package com.vaibhav.runbookos.modules.execution.domain;

public enum StepStatus {
  QUEUED,
  RUNNING,
  WAITING,
  APPROVED,
  DENIED,
  SUCCEEDED,
  FAILED,
  SKIPPED
}
