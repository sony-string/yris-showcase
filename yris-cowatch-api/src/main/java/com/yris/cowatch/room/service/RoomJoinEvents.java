package com.yris.cowatch.room.service;

import com.yris.cowatch.common.exception.YrisException;
import com.yris.cowatch.common.usage.JoinEventOutcome;

/** 입장 판정의 결과 이름({@code room.join} 로그·지표의 {@code result})을 이용 사건의 닫힌 결과 값으로 바꾼다. */
final class RoomJoinEvents {

  private RoomJoinEvents() {}

  /**
   * 결과 이름이 {@code NEW}·{@code EXISTING}으로 정해진 뒤에도 방 상태 재조회나 저장소 예외로 입장이 실패할 수 있다. 그때는 예외로 판정한다 —
   * 409·5xx로 끝난 입장을 입장으로 세지 않게.
   *
   * @param result 입장 판정이 정한 결과 이름. 모르면 null
   * @param failure 입장을 끝낸 예외. 성공이면 null
   * @return 사건 줄의 결과 — 모르는 이름·null은 {@link JoinEventOutcome#ERROR}
   */
  static JoinEventOutcome outcome(String result, Throwable failure) {
    if (failure != null && ("NEW".equals(result) || "EXISTING".equals(result))) {
      return failure instanceof YrisException e ? of(e.errorCode().slug()) : JoinEventOutcome.ERROR;
    }
    return of(result);
  }

  private static JoinEventOutcome of(String result) {
    if (result == null) {
      return JoinEventOutcome.ERROR;
    }
    return switch (result) {
      case "NEW" -> JoinEventOutcome.NEW;
      case "EXISTING" -> JoinEventOutcome.EXISTING;
      case "CODE_REQUIRED" -> JoinEventOutcome.CODE_REQUIRED;
      case "WRONG_CODE" -> JoinEventOutcome.WRONG_CODE;
      case JoinCodes.FORMAT_INVALID -> JoinEventOutcome.CODE_FORMAT_INVALID;
      case "ATTEMPTS_EXCEEDED" -> JoinEventOutcome.ATTEMPTS_EXCEEDED;
      case "kicked" -> JoinEventOutcome.KICKED;
      case "room-not-found" -> JoinEventOutcome.ROOM_NOT_FOUND;
      case "room-ended" -> JoinEventOutcome.ROOM_ENDED;
      default -> JoinEventOutcome.ERROR;
    };
  }
}
