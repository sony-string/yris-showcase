package com.yris.admin.crossdb.core.entity;

/**
 * {@code yris_core.policy_document.lang} 어휘. core-api 가 enum 이름 대문자({@code KO}·{@code EN})로 저장하므로
 * 이름을 그대로 맞춘다 — 바꾸면 사용자 정책 페이지가 본문을 못 찾는다.
 */
public enum PolicyLanguage {
  KO,
  EN
}
