package com.vaibhav.runbookos.apitests.support;

import io.restassured.builder.RequestSpecBuilder;
import io.restassured.config.HttpClientConfig;
import io.restassured.config.RestAssuredConfig;
import io.restassured.http.ContentType;
import io.restassured.specification.RequestSpecification;
import java.util.UUID;

public final class RequestSpecFactory {

  private final ApiTestConfig config;
  private final HmacTestSigner signer;
  private final RestAssuredConfig restConfig;

  public RequestSpecFactory(ApiTestConfig config) {
    this.config = config;
    this.signer = new HmacTestSigner(config.hmacSecret());
    this.restConfig =
        RestAssuredConfig.config()
            .httpClient(
                HttpClientConfig.httpClientConfig()
                    .setParam("http.connection.timeout", 10_000)
                    .setParam("http.socket.timeout", 15_000));
  }

  public RequestSpecification anonymousJson() {
    return baseBuilder().setContentType(ContentType.JSON).setAccept(ContentType.JSON).build();
  }

  public RequestSpecification bearerJson(String accessToken) {
    return baseBuilder()
        .setContentType(ContentType.JSON)
        .setAccept(ContentType.JSON)
        .addHeader("Authorization", "Bearer " + accessToken)
        .build();
  }

  public RequestSpecification signedWebhook(
      String deliveryId, String nonce, String timestamp, String rawBody) {
    String signature = signer.sign(timestamp, nonce, rawBody);
    return baseBuilder()
        .setContentType(ContentType.JSON)
        .setAccept(ContentType.JSON)
        .addHeader("X-Delivery-ID", deliveryId)
        .addHeader("X-Webhook-Nonce", nonce)
        .addHeader("X-Webhook-Timestamp", timestamp)
        .addHeader("X-Webhook-Signature", "sha256=" + signature)
        .setBody(rawBody)
        .build();
  }

  public RequestSpecification signedInternalCallback(
      String nonce, String timestamp, String rawBody) {
    String signature = signer.sign(timestamp, nonce, rawBody);
    return baseBuilder()
        .setContentType(ContentType.JSON)
        .setAccept(ContentType.JSON)
        .addHeader("X-Internal-Timestamp", timestamp)
        .addHeader("X-Internal-Nonce", nonce)
        .addHeader("X-Internal-Signature", signature)
        .setBody(rawBody)
        .build();
  }

  public ApiTestConfig config() {
    return config;
  }

  public HmacTestSigner signer() {
    return signer;
  }

  private RequestSpecBuilder baseBuilder() {
    return new RequestSpecBuilder()
        .setBaseUri(config.baseUrl())
        .setConfig(restConfig)
        .addHeader("X-Correlation-ID", "api-test-" + UUID.randomUUID());
  }
}
