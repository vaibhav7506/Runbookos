package com.vaibhav.runbookos.apitests.support;

public record ApiTestConfig(String baseUrl, String hmacSecret, long maxResponseMs) {

  public static final String DEFAULT_BASE_URL = "http://localhost:8080";
  public static final String DEFAULT_HMAC_SECRET =
      "local-development-hmac-secret-change-before-production";
  public static final long DEFAULT_MAX_RESPONSE_MS = 3000L;

  public ApiTestConfig {
    if (baseUrl == null || baseUrl.isBlank()) {
      throw new IllegalArgumentException("api.baseUrl must not be blank");
    }
    if (hmacSecret == null || hmacSecret.length() < 32) {
      throw new IllegalArgumentException("api.hmacSecret must be at least 32 characters");
    }
    if (maxResponseMs <= 0) {
      throw new IllegalArgumentException("api.maxResponseMs must be positive");
    }
    baseUrl = baseUrl.replaceAll("/+$", "");
  }

  public static ApiTestConfig load() {
    String baseUrl =
        firstNonBlank(
            System.getProperty("api.baseUrl"), System.getenv("API_BASE_URL"), DEFAULT_BASE_URL);
    String hmacSecret =
        firstNonBlank(
            System.getProperty("api.hmacSecret"),
            System.getenv("INTERNAL_HMAC_SECRET"),
            DEFAULT_HMAC_SECRET);
    String maxMsRaw =
        firstNonBlank(
            System.getProperty("api.maxResponseMs"),
            System.getenv("API_MAX_RESPONSE_MS"),
            Long.toString(DEFAULT_MAX_RESPONSE_MS));
    return new ApiTestConfig(baseUrl, hmacSecret, Long.parseLong(maxMsRaw));
  }

  private static String firstNonBlank(String... values) {
    for (String value : values) {
      if (value != null && !value.isBlank()) {
        return value.trim();
      }
    }
    return "";
  }
}
