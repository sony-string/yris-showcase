package com.yris.cowatch.chat.service;

/**
 * 메시지 처리 상태 — 저장 항목 {@code moderation}·REST {@code moderation}·실시간 원소 {@code f}에 와이어 값 문자열로 싣는다.
 *
 * <p>와이어에서는 닫힌 enum이 아니라 문자열이다(계약 1-2절). 후속 값(스포일러 등)은 그 티켓이 더한다.
 */
public enum ModerationStatus {

  /** 통과. 실시간 원소에서는 생략한다. */
  CLEAN("clean"),

  /** 가림(욕설). */
  PROFANITY("profanity");

  private final String wireValue;

  ModerationStatus(String wireValue) {
    this.wireValue = wireValue;
  }

  /** 와이어·저장 값. */
  public String wireValue() {
    return wireValue;
  }
}
