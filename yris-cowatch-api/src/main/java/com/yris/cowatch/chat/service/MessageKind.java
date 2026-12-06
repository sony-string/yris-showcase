package com.yris.cowatch.chat.service;

/**
 * 채팅 메시지 종류와 그 규칙 표 — 누가 보낼 수 있는지 · 저장하는지 · 실시간 원소의 {@code t} 값. 종류 규칙은 이 표 하나에만 둔다.
 *
 * <p>SEND 본문의 {@code kind}는 {@link #fromSend}로 읽는다. 입장 알림({@link #JOIN})은 서버만 만들므로 SEND로 오면 거부된다.
 */
public enum MessageKind {

  /** 일반 채팅 — 누구나, 저장, 원소에 {@code t} 없음. */
  CHAT(Sender.ANYONE, true, null),

  /** 안내 — 시스템 계정(봇)만, 저장하지 않고 실시간으로만 보낸다. */
  NOTICE(Sender.SYSTEM_ACCOUNT, false, "notice"),

  /** 입장 알림 — 서버만, 저장. */
  JOIN(Sender.SERVER, true, "join");

  private final Sender sender;
  private final boolean stored;
  private final String wireValue;

  MessageKind(Sender sender, boolean stored, String wireValue) {
    this.sender = sender;
    this.stored = stored;
    this.wireValue = wireValue;
  }

  /**
   * SEND 본문의 {@code kind}를 읽는다.
   *
   * @param kind 본문의 {@code kind} — 없거나 JSON null이면 null
   * @return 없으면 {@link #CHAT}, 아는 와이어 값이면 그 종류, 모르는 값이면 null
   */
  public static MessageKind fromSend(String kind) {
    if (kind == null) {
      return CHAT;
    }
    for (MessageKind value : values()) {
      if (kind.equals(value.wireValue)) {
        return value;
      }
    }
    return null;
  }

  /**
   * @param systemAccount 보낸 연결의 토큰이 시스템 계정인지
   * @return SEND로 이 종류를 보낼 수 있는지
   */
  public boolean sendableBy(boolean systemAccount) {
    return switch (sender) {
      case ANYONE -> true;
      case SYSTEM_ACCOUNT -> systemAccount;
      case SERVER -> false;
    };
  }

  /**
   * @return DynamoDB에 저장해 최근 50개에 남는지
   */
  public boolean stored() {
    return stored;
  }

  /**
   * @return 저장 항목 {@code kind}·실시간 원소 {@code t}의 값 — 일반 채팅은 null(생략)
   */
  public String wireValue() {
    return wireValue;
  }

  /** 보낼 수 있는 쪽. */
  private enum Sender {
    ANYONE,
    SYSTEM_ACCOUNT,
    SERVER
  }
}
