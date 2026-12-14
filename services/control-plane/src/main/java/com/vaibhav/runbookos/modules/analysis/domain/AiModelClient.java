package com.vaibhav.runbookos.modules.analysis.domain;

public interface AiModelClient {
  boolean supports(AiProvider provider);

  ModelResult analyze(AiProviderConfig config, String prompt);

  record ModelResult(AnalysisOutput output, int inputTokens, int outputTokens) {}
}
