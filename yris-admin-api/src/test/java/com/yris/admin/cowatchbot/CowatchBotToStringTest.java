package com.yris.admin.cowatchbot;

import static org.assertj.core.api.Assertions.assertThat;

import com.yris.admin.common.config.CowatchBotProperties;
import com.yris.admin.cowatchbot.dto.api.external.request.CowatchBotCreateRequest;
import com.yris.admin.cowatchbot.dto.api.external.request.CowatchBotSettingsRequest;
import com.yris.admin.cowatchbot.dto.interdomain.command.CreateCowatchBotCommand;
import com.yris.admin.cowatchbot.service.SystemTokenOutcome;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.StringNode;

/** FDH-320 케이스 127 · FDH-341 케이스 58(toString 부분) — 토큰이 실리는 타입의 {@code toString}에 값이 없다(NFR-1). */
class CowatchBotToStringTest {

  private static final String RT1 = "eyJhbGciOiJIUzI1NiJ9.rt1-payload.rt1-sig";
  private static final String TOKEN = "example-bot-supervisor-token-for-tests";

  @Test
  @DisplayName(
      "FDH-320 케이스 127 · FDH-341 케이스 58 — 요청 DTO·서비스 입력 record·첫 RT 결과·CowatchBotProperties")
  void noSecretsInToString() {
    JsonNode value = StringNode.valueOf(RT1);
    List<Object> carriers =
        List.of(
            new CowatchBotCreateRequest(value, value),
            new CowatchBotSettingsRequest(value, value),
            new CreateCowatchBotCommand(value, value, "admin-example"),
            new SystemTokenOutcome.Issued(RT1),
            new CowatchBotProperties(new CowatchBotProperties.Supervisor("http://x", TOKEN)));

    for (Object carrier : carriers) {
      assertThat(carrier.toString())
          .as(carrier.getClass().getSimpleName())
          .doesNotContain(RT1)
          .doesNotContain(TOKEN)
          .doesNotContain("payload");
    }
  }
}
