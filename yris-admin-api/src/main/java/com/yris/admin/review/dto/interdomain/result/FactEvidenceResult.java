package com.yris.admin.review.dto.interdomain.result;

import tools.jackson.databind.JsonNode;

/**
 * 사실 하나의 근거.
 *
 * @param episode 회차
 * @param block 블록
 * @param foldKey 저장 키
 * @param ordinal 같은 키 안 순번
 * @param evidenceKind 근거 종류
 * @param plotBasis 줄거리 판정 종류 — 인용 줄 근거가 아니면 {@code null}
 * @param state 근거 상태
 * @param preCorrection 교정된 사실이라 근거가 교정 전 값의 것인가
 * @param lines 인용 줄 — 원천이 바뀌었거나 믿을 수 없으면 {@code null}
 * @param wiki 위키 주소 재료 — 위키 근거가 아니면 {@code null}
 * @param enrichment 보강 근거 — 보강 사실이 아니면 {@code null}
 */
public record FactEvidenceResult(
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

  /**
   * 위키 주소 재료.
   *
   * @param pageTitle 회차 페이지 제목
   * @param revisionRecorded 추출 때 읽은 개정 번호
   * @param revisionCurrent 지금 청크의 개정 번호
   * @param recordedUrl 추출 당시 판의 주소 — 호스트가 없거나 개정 번호가 쓸 수 없는 값이면 {@code null}
   * @param currentUrl 지금 페이지 주소 — 호스트가 없으면 {@code null}
   */
  public record Wiki(
      String pageTitle,
      String revisionRecorded,
      String revisionCurrent,
      String recordedUrl,
      String currentUrl) {}

  /**
   * 보강 근거.
   *
   * @param candidateContent 승격한 후보의 문장
   * @param refFacts 후보가 참조한 자막 파생 사실
   */
  public record Enrichment(String candidateContent, JsonNode refFacts) {}
}
