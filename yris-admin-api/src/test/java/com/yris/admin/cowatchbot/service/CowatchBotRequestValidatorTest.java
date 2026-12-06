package com.yris.admin.cowatchbot.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.yris.admin.common.exception.ErrorCode;
import com.yris.admin.cowatchbot.exception.CowatchBotException;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 형식 검사(SPEC-FDH-307-admin-be §3.1·§3.2 형식 열·§3.3 · SPEC-FDH-336-admin-be §3.2·§3.3) — 값 규칙은 보지
 * 않는다.
 */
class CowatchBotRequestValidatorTest {

  private static final JsonMapper JSON = JsonMapper.builder().build();

  private static final String NOTICE =
      "{\"leadSec\":120,\"nextEpisodeText\":\"곧\",\"finalEpisodeText\":\"끝\"}";

  static JsonNode json(String raw) {
    return JSON.readTree(raw);
  }

  /** 정상 설정의 한 칸만 바꾼 JSON — {@code value}는 JSON 원문(null 이면 칸을 뺀다). */
  static JsonNode settingsWith(String field, String value) {
    JsonNode base =
        json(
            """
            {"cowatchTitleId":3,"startCowatchEpisodeId":49,"endCowatchEpisodeId":2233,
             "roomTitle":"진격의 거인 정주행","reopenAfterFinal":true,"endTrimSec":0,
             "waitNotice":%s}
            """
                .formatted(NOTICE));
    tools.jackson.databind.node.ObjectNode copy = (tools.jackson.databind.node.ObjectNode) base;
    if (value == null) {
      copy.remove(field);
    } else {
      copy.set(field, json(value));
    }
    return copy;
  }

  @Test
  @DisplayName("FDH-341 케이스 3·4·5(단위) — 닉네임은 다듬지 않고, 코드 포인트 1~50 이면 그대로 돌려준다")
  void nicknameKeptAsIs() {
    for (String nickname :
        new String[] {
          "진격봇 왕자", "  진격봇 ", "   ", "진격\n봇", "a\u0007", "가", "가".repeat(50), "😀".repeat(50)
        }) {
      String body = "{\"nickname\":%s}".formatted(JSON.writeValueAsString(nickname));
      assertThat(CowatchBotRequestValidator.nickname(json(body))).isEqualTo(nickname);
    }
  }

  @Test
  @DisplayName("FDH-341 케이스 5·6(단위) — 빈 값·51자·이모지 51개, 칸 없음·null·숫자·배열·최상위 배열은 400 nickname")
  void nicknameFormat() {
    for (String body :
        new String[] {
          "{\"nickname\":\"\"}",
          "{\"nickname\":\"%s\"}".formatted("가".repeat(51)),
          "{\"nickname\":\"%s\"}".formatted("😀".repeat(51)),
          "{}",
          "{\"nickname\":null}",
          "{\"nickname\":3}",
          "{\"nickname\":[\"a\"]}",
          "[]"
        }) {
      assertInvalid(() -> CowatchBotRequestValidator.nickname(json(body)), "nickname");
    }
    assertInvalid(() -> CowatchBotRequestValidator.nickname(null), "nickname");
  }

  @Test
  @DisplayName(
      "FDH-341 케이스 42·43(단위) — accountUid 는 대소문자 무관 UUID 문자열, 소문자로 읽는다. 없음·null·숫자·\"abc\"는 400")
  void accountUidFormat() {
    String upper = "0199A4E7-7C3B-7D21-9F40-2B6C1E8A5D07";
    assertThat(CowatchBotRequestValidator.accountUid(json("\"" + upper + "\"")))
        .hasToString(upper.toLowerCase(java.util.Locale.ROOT));
    for (String raw : new String[] {"null", "3", "\"abc\""}) {
      assertInvalid(() -> CowatchBotRequestValidator.accountUid(json(raw)), "accountUid");
    }
    assertInvalid(() -> CowatchBotRequestValidator.accountUid(null), "accountUid");
  }

  @Test
  @DisplayName("FDH-341 케이스 38(단위) — 지우기 경로 uid: abc·0199a4e7 는 400 uid, 대문자 정식 표기는 소문자")
  void accountPathFormat() {
    assertInvalid(() -> CowatchBotRequestValidator.accountPath("abc"), "uid");
    assertInvalid(() -> CowatchBotRequestValidator.accountPath("0199a4e7"), "uid");
    assertThat(CowatchBotRequestValidator.accountPath("0199A4E7-7C3B-7D21-9F40-2B6C1E8A5D09"))
        .hasToString("0199a4e7-7c3b-7d21-9f40-2b6c1e8a5d09");
  }

  @Test
  @DisplayName("설정 — 타입이 맞으면 그대로 읽는다")
  void readsSettings() {
    BotSettings settings = CowatchBotRequestValidator.settings(settingsWith("endTrimSec", "90"));

    assertThat(settings.cowatchTitleId()).isEqualTo(3);
    assertThat(settings.startCowatchEpisodeId()).isEqualTo(49);
    assertThat(settings.endCowatchEpisodeId()).isEqualTo(2233);
    assertThat(settings.roomTitle()).isEqualTo("진격의 거인 정주행");
    assertThat(settings.reopenAfterFinal()).isTrue();
    assertThat(settings.endTrimSec()).isEqualTo(90);
    assertThat(settings.waitNotice()).isEqualTo(new BotSettings.WaitNotice(120, "곧", "끝"));
  }

  @Test
  @DisplayName("케이스 33 — 대기 안내가 없거나 null 이면 §3.3 기본값, 다시 열기를 꺼도 마지막 화 문구는 같은 값")
  void defaultsWaitNotice() {
    for (String value : new String[] {null, "null"}) {
      JsonNode node = settingsWith("waitNotice", value);
      ((tools.jackson.databind.node.ObjectNode) node).put("reopenAfterFinal", false);

      BotSettings.WaitNotice notice = CowatchBotRequestValidator.settings(node).waitNotice();

      assertThat(notice.leadSec()).isEqualTo(120);
      assertThat(notice.nextEpisodeText()).isEqualTo("곧 다음 화가 시작돼요. 잠시만 기다려 주세요!");
      assertThat(notice.finalEpisodeText()).isEqualTo("마지막 화예요. 곧 방이 닫히고 로비에 처음부터 새 방이 열려요.");
    }
  }

  @Test
  @DisplayName("케이스 34 — 대기 안내 칸 일부가 빠지거나 null·객체가 아니면 400")
  void waitNoticeFormat() {
    assertInvalid(
        () ->
            CowatchBotRequestValidator.settings(
                settingsWith(
                    "waitNotice", "{\"nextEpisodeText\":\"곧\",\"finalEpisodeText\":\"끝\"}")),
        "settings.waitNotice.leadSec");
    assertInvalid(
        () ->
            CowatchBotRequestValidator.settings(
                settingsWith(
                    "waitNotice",
                    "{\"leadSec\":120,\"nextEpisodeText\":null,\"finalEpisodeText\":\"끝\"}")),
        "settings.waitNotice.nextEpisodeText");
    assertInvalid(
        () -> CowatchBotRequestValidator.settings(settingsWith("waitNotice", "\"x\"")),
        "settings.waitNotice");
  }

  @Test
  @DisplayName("케이스 47(형식 부분) — 범위 밖 정수도 형식은 통과한다. long 을 넘으면 부호대로 끝값으로 접는다")
  void endTrimAnyIntegerPassesFormat() {
    assertThat(
            CowatchBotRequestValidator.settings(settingsWith("endTrimSec", "10000000000"))
                .endTrimSec())
        .isEqualTo(10_000_000_000L);
    assertThat(CowatchBotRequestValidator.settings(settingsWith("endTrimSec", "-1")).endTrimSec())
        .isEqualTo(-1);
    assertThat(
            CowatchBotRequestValidator.settings(
                    settingsWith("endTrimSec", "100000000000000000000000000"))
                .endTrimSec())
        .isEqualTo(Long.MAX_VALUE);
    assertThat(
            CowatchBotRequestValidator.settings(
                    settingsWith("endTrimSec", "-100000000000000000000000000"))
                .endTrimSec())
        .isEqualTo(Long.MIN_VALUE);
  }

  @Test
  @DisplayName("케이스 48 — 앞당김 초 1.5·\"90\"·null·칸 없음은 400")
  void endTrimFormat() {
    for (String value : new String[] {"1.5", "\"90\"", "null", null}) {
      assertInvalid(
          () -> CowatchBotRequestValidator.settings(settingsWith("endTrimSec", value)),
          "settings.endTrimSec");
    }
  }

  @Test
  @DisplayName("케이스 50 — 안내 초 1.5·\"120\"·null 은 400")
  void leadSecFormat() {
    for (String value : new String[] {"1.5", "\"120\"", "null"}) {
      assertInvalid(
          () ->
              CowatchBotRequestValidator.settings(
                  settingsWith(
                      "waitNotice",
                      "{\"leadSec\":%s,\"nextEpisodeText\":\"곧\",\"finalEpisodeText\":\"끝\"}"
                          .formatted(value))),
          "settings.waitNotice.leadSec");
    }
  }

  @Test
  @DisplayName(
      "케이스 58 — 세 id 0·-1·\"3\"·1.5, roomTitle null, reopenAfterFinal \"true\", settings 없음은 400")
  void settingsFormat() {
    for (String field :
        new String[] {"cowatchTitleId", "startCowatchEpisodeId", "endCowatchEpisodeId"}) {
      for (String value : new String[] {"0", "-1", "\"3\"", "1.5"}) {
        assertInvalid(
            () -> CowatchBotRequestValidator.settings(settingsWith(field, value)),
            "settings." + field);
      }
    }
    assertInvalid(
        () -> CowatchBotRequestValidator.settings(settingsWith("roomTitle", "null")),
        "settings.roomTitle");
    assertInvalid(
        () -> CowatchBotRequestValidator.settings(settingsWith("reopenAfterFinal", "\"true\"")),
        "settings.reopenAfterFinal");
    assertInvalid(() -> CowatchBotRequestValidator.settings(null), "settings");
    assertInvalid(() -> CowatchBotRequestValidator.settings(json("[]")), "settings");
  }

  @Test
  @DisplayName("케이스 79 — 경로 botId 는 대소문자를 가리지 않는 UUID 정식 표기, 감독에는 소문자")
  void botIdCanonical() {
    String upper = "5F0C2B1E-0000-7000-8000-00000000000F";

    UUID parsed = CowatchBotRequestValidator.botId(upper);

    assertThat(parsed.toString()).isEqualTo("5f0c2b1e-0000-7000-8000-00000000000f");
    for (String raw :
        new String[] {"abc", "5f0c2b1e", "5f0c2b1e00007000800000000000000f", "1-1-1-1-1"}) {
      assertInvalid(() -> CowatchBotRequestValidator.botId(raw), "botId");
    }
  }

  @Test
  @DisplayName("케이스 107 — applyMode 는 없음·null·두 값만, \"LATER\"·1 은 400")
  void applyModeFormat() {
    assertThat(CowatchBotRequestValidator.applyMode(null)).isNull();
    assertThat(CowatchBotRequestValidator.applyMode(json("null"))).isNull();
    assertThat(CowatchBotRequestValidator.applyMode(json("\"NEXT_ROUND\"")))
        .isEqualTo(ApplyMode.NEXT_ROUND);
    assertThat(CowatchBotRequestValidator.applyMode(json("\"RESTART_NOW\"")))
        .isEqualTo(ApplyMode.RESTART_NOW);
    for (String raw : new String[] {"\"LATER\"", "1", "\"next_round\""}) {
      assertInvalid(() -> CowatchBotRequestValidator.applyMode(json(raw)), "applyMode");
    }
  }

  @Test
  @DisplayName("감독 응답 설정 — 형식 열만 보고 대기 안내는 필수다(케이스 67 재료)")
  void storedSettingsRequireWaitNotice() {
    assertThatThrownBy(
            () -> CowatchBotRequestValidator.storedSettings(settingsWith("waitNotice", null)))
        .isInstanceOf(CowatchBotRequestValidator.FormatViolation.class)
        .hasMessage("settings.waitNotice");
    assertThatThrownBy(
            () -> CowatchBotRequestValidator.storedSettings(settingsWith("endTrimSec", null)))
        .hasMessage("settings.endTrimSec");
    assertThat(
            CowatchBotRequestValidator.storedSettings(settingsWith("endTrimSec", "1500"))
                .endTrimSec())
        .isEqualTo(1500);
  }

  private static void assertInvalid(Runnable call, String field) {
    assertThatThrownBy(call::run)
        .isInstanceOf(CowatchBotException.class)
        .hasMessage(field + " is invalid")
        .satisfies(
            thrown ->
                assertThat(((CowatchBotException) thrown).getErrorCode())
                    .isEqualTo(ErrorCode.INVALID_REQUEST));
  }
}
