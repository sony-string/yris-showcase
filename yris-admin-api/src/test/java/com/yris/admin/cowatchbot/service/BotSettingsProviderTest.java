package com.yris.admin.cowatchbot.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.yris.admin.cowatchbot.exception.CowatchBotException;
import com.yris.admin.crossdb.cowatch.entity.Provider;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * 봇 {@code settings.provider}(SPEC-FDH-409-admin §3.6) — 요청은 빈 칸을 흐름에 넘기고, 감독 옛 저장값은 넷플릭스로
 * 읽는다(A50).
 */
class BotSettingsProviderTest {

  private static final ObjectMapper JSON = new ObjectMapper();

  @Test
  @DisplayName("A50 — 감독이 provider 없는 settings를 돌려주면 NETFLIX")
  void storedWithoutProviderIsNetflix() {
    assertThat(CowatchBotRequestValidator.storedSettings(settings()).provider())
        .isEqualTo(Provider.NETFLIX);
    ObjectNode tving = settings();
    tving.put("provider", "TVING");
    assertThat(CowatchBotRequestValidator.storedSettings(tving).provider())
        .isEqualTo(Provider.TVING);
    ObjectNode coupangPlay = settings();
    coupangPlay.put("provider", "COUPANG_PLAY");
    assertThat(CowatchBotRequestValidator.storedSettings(coupangPlay).provider())
        .isEqualTo(Provider.COUPANG_PLAY);
    assertThat(CowatchBotRequestValidator.settings(coupangPlay).provider())
        .as("cowatch-extension#66 — 요청도 COUPANG_PLAY를 받는다")
        .isEqualTo(Provider.COUPANG_PLAY);
  }

  @Test
  @DisplayName("§3.6 — 요청의 provider 없음·null은 null(흐름이 채운다), WAVVE·숫자는 400 settings.provider")
  void requestProvider() {
    assertThat(CowatchBotRequestValidator.settings(settings()).provider()).isNull();
    ObjectNode nulled = settings();
    nulled.putNull("provider");
    assertThat(CowatchBotRequestValidator.settings(nulled).provider()).isNull();
    for (Object bad : new Object[] {"WAVVE", 1, "tving", "COUPANG", "coupang_play"}) {
      ObjectNode node = settings();
      if (bad instanceof String text) {
        node.put("provider", text);
      } else {
        node.put("provider", (Integer) bad);
      }
      assertThatThrownBy(() -> CowatchBotRequestValidator.settings(node))
          .isInstanceOf(CowatchBotException.class)
          .hasMessageContaining("settings.provider");
    }
  }

  @Test
  @DisplayName("§3.6 — 감독 본문은 provider를 끝 칸에 싣는다")
  void serializesProviderLast() {
    BotSettings settings =
        CowatchBotRequestValidator.settings(settings()).withProvider(Provider.TVING);
    var keys = JSON.valueToTree(settings).propertyNames();
    assertThat(keys).last().isEqualTo("provider");
    assertThat(JSON.valueToTree(settings).get("provider").asString()).isEqualTo("TVING");
  }

  private static ObjectNode settings() {
    ObjectNode node = JSON.createObjectNode();
    node.put("cowatchTitleId", 17);
    node.put("startCowatchEpisodeId", 4127);
    node.put("endCowatchEpisodeId", 4130);
    node.put("roomTitle", "주술회전 정주행");
    node.put("reopenAfterFinal", true);
    node.put("endTrimSec", 0);
    ObjectNode notice = node.putObject("waitNotice");
    notice.put("leadSec", 120);
    notice.put("nextEpisodeText", "");
    notice.put("finalEpisodeText", "");
    return node;
  }
}
