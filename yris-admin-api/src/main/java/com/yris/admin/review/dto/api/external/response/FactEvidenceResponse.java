package com.yris.admin.review.dto.api.external.response;

import tools.jackson.databind.JsonNode;

/**
 * 사실 하나의 근거.
 *
 * <p>인용 줄은 원천이 바뀌었거나 믿을 수 없으면 비어 있다(링크 재료는 남는다). 위키 근거가 아니면 {@code wiki}가, 보강 사실이 아니면 {@code
 * enrichment}가 {@code null}이다.
 */
public record FactEvidenceResponse(
    int episode,
    String block,
    String foldKey,
    int ordinal,
    String evidenceKind,
    String plotBasis,
    String state,
    boolean preCorrection,
    JsonNode lines,
    Wiki wiki,
    Enrichment enrichment) {

  /** 위키 주소 재료. */
  public record Wiki(
      String pageTitle,
      String revisionRecorded,
      String revisionCurrent,
      String recordedUrl,
      String currentUrl) {}

  /** 보강 근거. */
  public record Enrichment(String candidateContent, JsonNode refFacts) {}
}
