package com.yris.admin.review.dto.interdomain.command;

import java.util.List;
import java.util.Map;

/**
 * 사실 목록 고치기 — 전부 검증 전 원문이다.
 *
 * @param animeId 작품
 * @param fact 고칠 사실
 * @param items 고칠 항목
 * @param reason 사유(선택)
 * @param actorName 적재자 — 세션에서 온다
 */
public record CorrectFactCommand(
    long animeId, FactRef fact, List<Item> items, String reason, String actorName) {

  /**
   * 사실 지목.
   *
   * @param episode 회차
   * @param block 블록 종류
   * @param foldKey 저장 키
   * @param ordinal 같은 키 안 순번
   */
  public record FactRef(Integer episode, String block, String foldKey, Integer ordinal) {}

  /**
   * 항목 하나.
   *
   * @param path 사실 안 경로 — 빈 문자열은 사실 자체
   * @param digest 지금 원소의 전체 지문
   * @param fields 바꿀 값 전체
   */
  public record Item(String path, String digest, Map<String, Object> fields) {}
}
