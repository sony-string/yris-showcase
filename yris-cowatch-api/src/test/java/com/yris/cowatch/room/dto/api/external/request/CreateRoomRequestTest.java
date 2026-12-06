package com.yris.cowatch.room.dto.api.external.request;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 생성 요청의 문자열 표현이 입장 코드를 가리는지. */
class CreateRoomRequestTest {

  private static final String CODE = "Zq7Xw9Pk2";

  @Test
  @DisplayName("생성 요청의 문자열에서 입장 코드를 ***로 가린다")
  void masksJoinCode() {
    String text =
        new CreateRoomRequest(
                "비번방", "PRIVATE", 17L, new CreateRoomRequest.EpisodeRange(4127L, 4138L), CODE)
            .toString();

    assertThat(text).doesNotContain(CODE).contains("joinCode=***").contains("비번방");
  }
}
