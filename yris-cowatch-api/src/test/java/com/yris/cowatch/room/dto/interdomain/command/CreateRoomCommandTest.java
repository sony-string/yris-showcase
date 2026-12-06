package com.yris.cowatch.room.dto.interdomain.command;

import static org.assertj.core.api.Assertions.assertThat;

import com.yris.cowatch.common.room.RoomVisibility;
import com.yris.cowatch.common.usage.UsageContext;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 생성 명령의 문자열 표현이 입장 코드를 가리는지. */
class CreateRoomCommandTest {

  private static final String CODE = "Zq7Xw9Pk2";

  @Test
  @DisplayName("생성 명령의 문자열에서 입장 코드를 ***로 가린다")
  void masksJoinCode() {
    String text =
        new CreateRoomCommand(
                UUID.randomUUID(),
                "비번방",
                RoomVisibility.PRIVATE,
                17,
                4127,
                4138,
                CODE,
                UsageContext.NONE)
            .toString();

    assertThat(text).doesNotContain(CODE).contains("joinCode=***");
  }

  @Test
  @DisplayName("생성 명령의 문자열에 기록 문맥(방문자 번호)을 싣지 않는다")
  void omitsUsage() {
    UUID visitor = UUID.fromString("0f8c2b1e-4a5d-4c3b-9e7f-112233445566");
    String text =
        new CreateRoomCommand(
                UUID.randomUUID(),
                "공개방",
                RoomVisibility.PUBLIC,
                17,
                4127,
                4138,
                null,
                new UsageContext(visitor, false, "web", false))
            .toString();

    assertThat(text).doesNotContain(visitor.toString()).doesNotContain("usage");
  }
}
