package com.yris.admin.cowatch;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

/**
 * 같이보기 Slack 알림 스위치 조회·변경(SPEC-FDH-300 §4 케이스 14·15). 표는 형제 cowatch-api 마이그레이션이 만든 것이다.
 *
 * <p>어드민의 정리({@code DatabaseCleaner})에는 cowatch-api 쪽과 달리 남겨 둘 설정 표 목록이 없어, 바탕이 cowatch DB를 비울 때
 * 마이그레이션이 심은 행도 함께 사라진다 — 그래서 매 테스트 앞에서 같은 행(id 1, 모두 꺼짐)을 다시 심는다. 바꾼 값은 바탕의 뒷정리가 행째 지운다.
 */
class CowatchSlackNotifyIT extends CowatchIntegrationTest {

  private static final List<String> KINDS = List.of("chat", "room", "join");

  @BeforeEach
  void seedSwitchRow() {
    cowatchDb
        .sql(
            "INSERT INTO slack_notify_config (id, chat_enabled, room_enabled, join_enabled)"
                + " VALUES (1, false, false, false)")
        .update();
  }

  @ParameterizedTest
  @ValueSource(strings = {"chat", "room", "join"})
  @DisplayName(
      "케이스 14 — GET → PUT {\"enabled\":true} → GET이면 그 알림만 true다, 다른 두 알림은 그대로다, 끄면 다시 false다")
  void turnsOneKindOnAndOff(String kind) {
    assertEnabled(get(kind), false);

    assertEnabled(put(kind, "{\"enabled\": true}"), true);
    assertEnabled(get(kind), true);
    KINDS.stream().filter(other -> !other.equals(kind)).forEach(o -> assertEnabled(get(o), false));

    assertEnabled(put(kind, "{\"enabled\": false}"), false);
    assertEnabled(get(kind), false);
  }

  @ParameterizedTest
  @ValueSource(strings = {"chat", "room", "join"})
  @DisplayName("케이스 15 — PUT {}·\"yes\"·\"true\"는 400 invalid-request이고 값은 그대로다")
  void rejectsNonBooleanBodies(String kind) {
    for (String body : List.of("{}", "{\"enabled\": \"yes\"}", "{\"enabled\": \"true\"}")) {
      MvcTestResult result = put(kind, body);

      assertThat(result)
          .as(body)
          .hasStatus(HttpStatus.BAD_REQUEST)
          .bodyJson()
          .extractingPath("$.type")
          .isEqualTo("invalid-request");
      assertThat(result)
          .as(body)
          .bodyJson()
          .extractingPath("$.detail")
          .isEqualTo("enabled must be a boolean");
    }
    assertEnabled(get(kind), false);
  }

  private static String path(String kind) {
    return "/v1/cowatch-settings/" + kind + "-slack-notify";
  }

  private MvcTestResult get(String kind) {
    return mvc.get().uri(path(kind)).session(session()).exchange();
  }

  private MvcTestResult put(String kind, String body) {
    return mvc.put()
        .uri(path(kind))
        .session(session())
        .contentType(MediaType.APPLICATION_JSON)
        .content(body)
        .exchange();
  }

  private static void assertEnabled(MvcTestResult result, boolean enabled) {
    assertThat(result).hasStatusOk().bodyJson().extractingPath("$.enabled").isEqualTo(enabled);
  }
}
