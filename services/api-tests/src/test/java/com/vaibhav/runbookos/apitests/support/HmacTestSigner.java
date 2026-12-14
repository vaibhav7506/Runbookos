package com.vaibhav.runbookos.apitests.support;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.HexFormat;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

public final class HmacTestSigner {

  private final byte[] secretKey;

  public HmacTestSigner(String secret) {
    if (secret == null || secret.getBytes(StandardCharsets.UTF_8).length < 32) {
      throw new IllegalArgumentException("HMAC signing secret must be at least 32 bytes");
    }
    this.secretKey = secret.getBytes(StandardCharsets.UTF_8);
  }

  public String sign(String timestamp, String nonce, String rawBody) {
    String canonical = timestamp + "." + nonce + "." + rawBody;
    try {
      Mac mac = Mac.getInstance("HmacSHA256");
      mac.init(new SecretKeySpec(secretKey, "HmacSHA256"));
      byte[] digest = mac.doFinal(canonical.getBytes(StandardCharsets.UTF_8));
      return HexFormat.of().formatHex(digest);
    } catch (GeneralSecurityException ex) {
      throw new IllegalStateException("Unable to compute HMAC-SHA256 signature", ex);
    }
  }
}
