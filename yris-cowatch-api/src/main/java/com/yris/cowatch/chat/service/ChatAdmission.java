package com.yris.cowatch.chat.service;

/** 수락 판정 결과 — {@link ChatAdmissionScript}가 재전송 확인과 도배 판정을 한 번에 해서 돌려준다. */
public sealed interface ChatAdmission {

  /**
   * 새 메시지로 수락했다. 도배 수에 하나 더했다.
   *
   * @param messageId 이번에 발급한 messageId
   */
  record Accepted(String messageId) implements ChatAdmission {}

  /**
   * 이미 수락한 요청의 재전송이다. 도배 수에 넣지 않았다.
   *
   * @param messageId 처음 발급한 messageId
   */
  record Duplicate(String messageId) implements ChatAdmission {}

  /** 도배로 거부했다. 도배 수·재전송 확인 키 모두 쓰지 않았다. */
  record RateLimited() implements ChatAdmission {}
}
