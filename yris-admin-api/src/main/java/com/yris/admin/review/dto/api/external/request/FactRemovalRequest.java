package com.yris.admin.review.dto.api.external.request;

/**
 * 사실 목록 지우기 요청 본문 — 항목·회차 사실·대상 전체 중 한 단위.
 *
 * @param unit {@code item}·{@code fact}·{@code subject}
 * @param fact 지울 사실(대상 전체면 그 대상의 사실 하나) — 회차·블록·저장 키·순번
 * @param itemPath 항목 단위만 — 사실 안 원소 경로
 * @param itemDigest 항목 단위만 — 그 원소의 전체 지문
 * @param reason 사유(필수)
 */
public record FactRemovalRequest(
    String unit, FactTarget fact, String itemPath, String itemDigest, String reason) {

  /**
   * 사실 지목.
   *
   * @param episode 회차
   * @param block 블록 종류
   * @param foldKey 저장 키
   * @param ordinal 같은 키 안 순번(1부터)
   */
  public record FactTarget(Integer episode, String block, String foldKey, Integer ordinal) {}
}
