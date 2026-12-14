package com.vaibhav.runbookos.modules.approval.domain;

import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ApprovalCallbackNonceRepository
    extends JpaRepository<ApprovalCallbackNonce, UUID> {
  boolean existsByNonce(String nonce);
}
