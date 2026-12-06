package com.yris.admin.cowatchbot.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

import com.yris.admin.audit.service.AuditRecorder;
import com.yris.admin.common.exception.ErrorCode;
import com.yris.admin.cowatchbot.dto.interdomain.command.CreateCowatchBotCommand;
import com.yris.admin.cowatchbot.exception.CowatchBotException;
import com.yris.admin.cowatchbot.service.moderation.ModerationFixtures;
import com.yris.admin.member.service.MemberReader;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.StringNode;

/**
 * 서비스 흐름 중 감독·core 를 부르기 전에 끊기는 갈래(SPEC-FDH-307-admin-be §3.1 · SPEC-FDH-336-admin-be §3.3) — 실제 흐름
 * 전체는 통합 테스트가 본다.
 */
class CowatchBotServiceTest {

  private static final JsonMapper JSON = JsonMapper.builder().build();
  private static final String A = "0199a4e7-0000-7000-8000-000000005d07";

  private final BotSupervisorClient supervisor = mock(BotSupervisorClient.class);
  private final CoreSystemTokenClient core = mock(CoreSystemTokenClient.class);
  private final CowatchBotCatalogReader catalogReader = mock(CowatchBotCatalogReader.class);
  private final MemberReader memberReader = mock(MemberReader.class);
  private final AuditRecorder auditRecorder = mock(AuditRecorder.class);
  private final CowatchBotService service =
      new CowatchBotService(
          supervisor,
          core,
          new CowatchBotSettingsValidator(
              ModerationFixtures.moderator(), ModerationFixtures.forbiddenWords()),
          catalogReader,
          new CowatchBotResponseAssembler(memberReader, catalogReader),
          memberReader,
          auditRecorder);

  private static JsonNode settings(String roomTitle) {
    return JSON.readTree(
        """
        {"cowatchTitleId":3,"startCowatchEpisodeId":49,"endCowatchEpisodeId":2233,
         "roomTitle":"%s","reopenAfterFinal":true,"endTrimSec":0}
        """
            .formatted(roomTitle));
  }

  @Test
  @DisplayName("FDH-320 케이스 58(순서 부분) — 설정 형식 위반은 작품 읽기 전에 끊긴다 · 작품 읽기·계정 읽기·감독·core 0회")
  void formatFailsBeforeCatalog() {
    for (String settings :
        new String[] {
          "{\"cowatchTitleId\":0}", "{\"cowatchTitleId\":\"3\"}", "{\"cowatchTitleId\":1.5}", "null"
        }) {
      assertInvalid(
          () ->
              service.create(
                  new CreateCowatchBotCommand(
                      StringNode.valueOf(A), JSON.readTree(settings), "admin-example")),
          "settings.cowatchTitleId",
          "settings");
    }
    verifyNoInteractions(catalogReader, memberReader, supervisor, core);
  }

  @Test
  @DisplayName("케이스 44 — accountUid \"abc\" + 제목 금칙어는 400 accountUid is invalid(형식이 설정 값보다 먼저)")
  void accountUidFormatBeforeSettingsValue() throws IOException {
    JsonNode forbiddenTitle = settings("정주행 " + firstForbiddenWord());

    assertThatThrownBy(
            () ->
                service.create(
                    new CreateCowatchBotCommand(
                        StringNode.valueOf("abc"), forbiddenTitle, "admin-example")))
        .isInstanceOfSatisfying(
            CowatchBotException.class,
            exception -> {
              assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.INVALID_REQUEST);
              assertThat(exception.getMessage()).isEqualTo("accountUid is invalid");
            });
    verifyNoInteractions(catalogReader, memberReader, supervisor, core);
  }

  private static void assertInvalid(Runnable call, String... fields) {
    assertThatThrownBy(call::run)
        .isInstanceOfSatisfying(
            CowatchBotException.class,
            exception -> {
              assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.INVALID_REQUEST);
              assertThat(exception.getMessage())
                  .isIn(Arrays.stream(fields).map(field -> field + " is invalid").toList());
            });
  }

  private static String firstForbiddenWord() throws IOException {
    try (InputStream in =
        new ClassPathResource("cowatchbot/moderation/forbidden-words.txt").getInputStream()) {
      return new String(in.readAllBytes(), StandardCharsets.UTF_8)
          .lines()
          .map(String::strip)
          .filter(line -> !line.isEmpty() && !line.startsWith("#"))
          .findFirst()
          .orElseThrow();
    }
  }
}
