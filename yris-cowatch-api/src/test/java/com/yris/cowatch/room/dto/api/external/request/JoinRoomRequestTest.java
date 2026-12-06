package com.yris.cowatch.room.dto.api.external.request;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 입장 요청의 문자열 표현이 입장 코드를 가리는지. */
class JoinRoomRequestTest {

  private static final String CODE = "Zq7Xw9Pk2";

  @Test
  @DisplayName("입장 요청의 문자열에서 입장 코드를 ***로 가린다")
  void masksJoinCode() {
    assertThat(new JoinRoomRequest(CODE).toString()).doesNotContain(CODE).contains("joinCode=***");
  }

  @Test
  @DisplayName("코드가 없는 입장 요청의 문자열은 null로 적는다")
  void writesNullForMissingCode() {
    assertThat(new JoinRoomRequest(null).toString()).contains("joinCode=null");
  }
}
