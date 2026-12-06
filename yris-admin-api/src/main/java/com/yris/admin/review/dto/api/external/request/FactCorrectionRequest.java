package com.yris.admin.review.dto.api.external.request;

import java.util.List;
import java.util.Map;

/**
 * 사실 목록 고치기 요청 본문 — 사실 하나의 항목 여럿을 한 번에 고친다.
 *
 * <p>전부 검증 전 원문이다. 바꿀 값은 열린 객체로 받는다 — 필드 규칙 대조는 서버가 규칙 표로 한다.
 *
 * @param fact 고칠 사실 — 회차·블록·저장 키·순번
 * @param items 고칠 항목 — 경로마다 하나
 * @param reason 사유(선택)
 */
public record FactCorrectionRequest(FactTarget fact, List<Item> items, String reason) {

  /**
   * 사실 지목.
   *
   * @param episode 회차
   * @param block 블록 종류
   * @param foldKey 저장 키
   * @param ordinal 같은 키 안 순번(1부터)
   */
  public record FactTarget(Integer episode, String block, String foldKey, Integer ordinal) {}

  /**
   * 항목 하나.
   *
   * @param path 사실 안 경로 — 빈 문자열은 사실 자체의 필드다
   * @param digest 지금 원소의 전체 지문 — 경로가 비지 않을 때만
   * @param fields 바꿀 값 전체(대기 값을 포함한 최종 값). 지금 값과 같은 필드는 서버가 뺀다
   */
  public record Item(String path, String digest, Map<String, Object> fields) {}
}
