package com.yris.cowatch.room.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.yris.cowatch.common.room.RoomAccessException;
import com.yris.cowatch.common.room.RoomErrorCode;
import com.yris.cowatch.common.usage.JoinEventOutcome;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** 입장 결과 이름 → 이용 사건 결과 값. 값 목록은 닫혀 있고 모르는 이름은 error다. */
class RoomJoinEventsTest {

  @ParameterizedTest(name = "{0} → {1}")
  @CsvSource(
      nullValues = "NULL",
      value = {
        "NEW, new",
        "EXISTING, existing",
        "CODE_REQUIRED, code_required",
        "WRONG_CODE, wrong_code",
        "FORMAT_INVALID, code_format_invalid",
        "ATTEMPTS_EXCEEDED, attempts_exceeded",
        "kicked, kicked",
        "room-not-found, room_not_found",
        "room-ended, room_ended",
        "error, error",
        "join-condition-failed, error",
        "something-new, error",
        "NULL, error"
      })
  @DisplayName("예외 없이 끝난 판정은 결과 이름으로 바꾼다")
  void mapsResult(String result, String outcome) {
    assertThat(RoomJoinEvents.outcome(result, null).wireValue()).isEqualTo(outcome);
  }

  @Test
  @DisplayName("NEW 뒤 방 상태 재조회가 끝난 방으로 실패하면 room_ended다")
  void newThenRoomEnded() {
    assertThat(RoomJoinEvents.outcome("NEW", new RoomAccessException(RoomErrorCode.ROOM_ENDED)))
        .isEqualTo(JoinEventOutcome.ROOM_ENDED);
  }

  @Test
  @DisplayName("EXISTING 뒤 저장소 예외면 error다")
  void existingThenFailure() {
    assertThat(RoomJoinEvents.outcome("EXISTING", new RuntimeException("redis")))
        .isEqualTo(JoinEventOutcome.ERROR);
  }

  @Test
  @DisplayName("NEW·EXISTING이 아닌 결과는 예외가 있어도 결과 이름을 따른다")
  void failureKeepsSpecificResult() {
    assertThat(
            RoomJoinEvents.outcome(
                "WRONG_CODE", new RoomAccessException(RoomErrorCode.JOIN_CONDITION_FAILED)))
        .isEqualTo(JoinEventOutcome.WRONG_CODE);
  }

  @Test
  @DisplayName("값 목록은 10개로 닫혀 있다")
  void closedSet() {
    assertThat(JoinEventOutcome.values()).hasSize(10);
  }
}
