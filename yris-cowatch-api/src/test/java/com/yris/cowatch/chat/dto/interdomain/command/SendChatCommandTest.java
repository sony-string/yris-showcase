package com.yris.cowatch.chat.dto.interdomain.command;

import static org.assertj.core.api.Assertions.assertThat;

import com.yris.cowatch.common.usage.UsageContext;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 전송 명령의 문자열 표현이 방문자 번호를 싣지 않는지. */
class SendChatCommandTest {

  @Test
  @DisplayName("전송 명령의 문자열에서 방문자 번호를 가린다")
  void masksVisitor() {
    UUID visitor = UUID.fromString("0f8c2b1e-4a5d-4c3b-9e7f-112233445566");
    String text =
        new SendChatCommand(
                "r_1",
                UUID.randomUUID(),
                "s1",
                "req00001",
                "안녕",
                null,
                null,
                new UsageContext(visitor, false, "extension", false))
            .toString();

    assertThat(text).doesNotContain(visitor.toString()).contains("visitorId=***");
  }
}
