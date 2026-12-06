package com.yris.cowatch.common.realtime;

/** 방 바인딩 결과. */
public enum BindStatus {
  /** 브로커가 확인했다(로컬 구현은 늘 이것). */
  CONFIRMED,
  /** 브로커가 끊겼거나 1초 안에 확인이 없었다 — 구독은 그대로 받고 RECEIPT도 보낸다. */
  UNCONFIRMED
}
