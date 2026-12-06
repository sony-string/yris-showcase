package com.yris.admin.review.service;

import java.util.Arrays;
import java.util.Optional;

/**
 * 값 교정의 세 방식 — 무엇을 고치고 어디까지 번지는가가 다르다.
 *
 * <p>셋 다 같은 명령 유형({@code delta_correct})이고 계약 교정값의 모양만 다르다. 방식은 화면이 고르고, 근원 두 방식의 접기 키는 서버가 카드 대응에서
 * 채운다.
 */
public enum CorrectionMode {

  /** 이 뷰 한 장의 게시본만 고친다 — 다음 재물질화가 덮으면 사라지고 다른 경계·반대 언어·챗봇에는 닿지 않는다. */
  VIEW("view"),

  /**
   * 카드를 낸 원천 사실(고른 회차 사실 하나)의 값을 고친다 — 다음 반영 잡이나 「사실만 반영」에서 그 사실이 들어간 경계·두 언어 뷰가 다시 만들어진다. 사실 안 경로가
   * 있으면 그 원소의 항목 지문을 함께 싣는다.
   */
  SOURCE("source"),

  /**
   * 카드를 낸 원천 사실을 대상 전체로 지운다(카드 삭제) — 진행 회차 이하 모든 회차의 그 키 사실이 빠지고, 다음 반영에서 모든 경계·두 언어 뷰에서 사라진다. 회차
   * 사실 하나·항목 하나만 지우는 것은 사실 목록의 몫이다.
   */
  REMOVE("remove");

  private final String wire;

  CorrectionMode(String wire) {
    this.wire = wire;
  }

  /** 와이어 표기. */
  public String wire() {
    return wire;
  }

  /** 근원 사실을 건드리는 방식인가 — 계약 대상 키가 원어 뷰로 옮겨진다. */
  public boolean touchesSource() {
    return this != VIEW;
  }

  /** 와이어 표기에서. 모르는 값이면 비어 있다. */
  static Optional<CorrectionMode> fromWire(String raw) {
    return Arrays.stream(values()).filter(mode -> mode.wire.equals(raw)).findFirst();
  }
}
