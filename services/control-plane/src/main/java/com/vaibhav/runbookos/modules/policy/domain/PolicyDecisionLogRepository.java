package com.vaibhav.runbookos.modules.policy.domain;

import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface PolicyDecisionLogRepository extends JpaRepository<PolicyDecisionLog, UUID> {}
