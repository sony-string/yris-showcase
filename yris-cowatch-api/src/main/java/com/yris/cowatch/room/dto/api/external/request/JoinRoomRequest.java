package com.yris.cowatch.room.dto.api.external.request;

/**
 * 방 입장 요청 — 본문은 없어도 된다.
 *
 * @param joinCode 입장 코드 — 비번방 비참여자는 필수. 없음(필드 없음·null)과 빈 문자열(형식 위반)을 가른다. 공개방은 보지 않는다
 */
public record JoinRoomRequest(String joinCode) {

  /** 입장 코드를 가린다 — 요청이 로그·예외 메시지에 실려도 코드가 나가지 않게. */
  @Override
  public String toString() {
    return "JoinRoomRequest[joinCode=%s]".formatted(joinCode == null ? null : "***");
  }
}
