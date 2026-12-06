package com.yris.admin.cowatch;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

/**
 * 디스코드 초대 링크·편성 이벤트 스위치 조회·변경(SPEC-FDH-404 §4 케이스 17~20). 표는 형제 cowatch-api 마이그레이션(V22)이 만든 것이다.
 *
 * <p>바탕의 정리가 cowatch DB를 비울 때 마이그레이션이 심은 행도 사라지므로 매 테스트 앞에서 같은 행(id 1, 링크 없음, 꺼짐)을 다시 심는다(FDH-300과
 * 같다). 검사 경계값은 {@code DiscordInviteUrlTest}가 본다.
 */
class CowatchDiscordIT extends CowatchIntegrationTest {

  private static final String INVITE = "/v1/cowatch-settings/discord-invite";
  private static final String EVENTS = "/v1/cowatch-settings/discord-events";
  private static final Instant SEEDED_AT = Instant.parse("2026-01-01T00:00:00Z");

  @BeforeEach
  void seedConfigRow() {
    cowatchDb
        .sql(
            "INSERT INTO discord_config (id, invite_url, events_enabled, updated_at)"
                + " VALUES (1, NULL, false, :at)")
        .param("at", java.sql.Timestamp.from(SEEDED_AT))
        .update();
  }

  @Test
  @DisplayName(
      "케이스 17 — GET null → PUT \" https://discord.gg/abc \" → 응답·GET이 공백 지운 값이고 updated_at이 바뀐다")
  void savesTrimmedInvite() {
    assertInvite(get(INVITE), null);

    testClock().advance(Duration.ofMinutes(5));
    assertInvite(
        put(INVITE, "{\"inviteUrl\": \" https://discord.gg/abc \"}"), "https://discord.gg/abc");
    assertInvite(get(INVITE), "https://discord.gg/abc");
    assertThat(storedInviteUrl()).isEqualTo("https://discord.gg/abc");
    assertThat(updatedAt()).isEqualTo(NOW.plus(Duration.ofMinutes(5)));
    assertThat(storedEventsEnabled()).isFalse();
  }

  @Test
  @DisplayName("케이스 18 — PUT \"\"·\"  \"·null은 링크를 null로 적는다")
  void blankClearsInvite() {
    for (String body :
        List.of("{\"inviteUrl\": \"\"}", "{\"inviteUrl\": \"  \"}", "{\"inviteUrl\": null}")) {
      put(INVITE, "{\"inviteUrl\": \"https://discord.com/invite/abc\"}");
      assertThat(storedInviteUrl()).isEqualTo("https://discord.com/invite/abc");

      assertInvite(put(INVITE, body), null);
      assertThat(storedInviteUrl()).as(body).isNull();
    }
  }

  @Test
  @DisplayName("케이스 19 — 초대 주소 모양이 아니거나 문자열·null이 아니면 400 invalid-request이고 행은 그대로다")
  void rejectsInvalidInvite() {
    put(INVITE, "{\"inviteUrl\": \"https://discord.gg/keep\"}");
    for (String url :
        List.of(
            "http://discord.gg/abc",
            "https://evil.com/invite/abc",
            "https://discord.com/abc",
            "https://discord.gg/abc?x=1",
            "123")) {
      assertBadRequest(
          put(INVITE, "{\"inviteUrl\": \"" + url + "\"}"),
          "inviteUrl must be a Discord invite link");
    }
    for (String body : List.of("{\"inviteUrl\": 123}", "{\"inviteUrl\": true}", "{}")) {
      assertBadRequest(put(INVITE, body), "inviteUrl must be a string or null");
    }
    assertThat(storedInviteUrl()).isEqualTo("https://discord.gg/keep");
  }

  @Test
  @DisplayName("케이스 20 — GET false → PUT true → GET true · PUT {}·\"yes\"·\"true\"는 400이고 값은 그대로다")
  void togglesEvents() {
    assertEnabled(get(EVENTS), false);
    assertEnabled(put(EVENTS, "{\"enabled\": true}"), true);
    assertEnabled(get(EVENTS), true);

    for (String body : List.of("{}", "{\"enabled\": \"yes\"}", "{\"enabled\": \"true\"}")) {
      assertBadRequest(put(EVENTS, body), "enabled must be a boolean");
    }
    assertEnabled(get(EVENTS), true);
    assertThat(storedInviteUrl()).isNull();

    assertEnabled(put(EVENTS, "{\"enabled\": false}"), false);
    assertEnabled(get(EVENTS), false);
  }

  private String storedInviteUrl() {
    // single()은 NULL 값을 거절한다 — 한 행짜리 목록에서 꺼낸다.
    return cowatchDb
        .sql("SELECT invite_url FROM discord_config")
        .query(String.class)
        .list()
        .getFirst();
  }

  private boolean storedEventsEnabled() {
    return cowatchDb.sql("SELECT events_enabled FROM discord_config").query(Boolean.class).single();
  }

  private Instant updatedAt() {
    return cowatchDb
        .sql("SELECT updated_at FROM discord_config")
        .query(java.sql.Timestamp.class)
        .single()
        .toInstant();
  }

  private MvcTestResult get(String path) {
    return mvc.get().uri(path).session(session()).exchange();
  }

  private MvcTestResult put(String path, String body) {
    return mvc.put()
        .uri(path)
        .session(session())
        .contentType(MediaType.APPLICATION_JSON)
        .content(body)
        .exchange();
  }

  private static void assertInvite(MvcTestResult result, String inviteUrl) {
    assertThat(result).hasStatusOk().bodyJson().extractingPath("$.inviteUrl").isEqualTo(inviteUrl);
  }

  private static void assertEnabled(MvcTestResult result, boolean enabled) {
    assertThat(result).hasStatusOk().bodyJson().extractingPath("$.enabled").isEqualTo(enabled);
  }

  private static void assertBadRequest(MvcTestResult result, String detail) {
    assertThat(result)
        .hasStatus(HttpStatus.BAD_REQUEST)
        .bodyJson()
        .extractingPath("$.type")
        .isEqualTo("invalid-request");
    assertThat(result).bodyJson().extractingPath("$.detail").isEqualTo(detail);
  }
}
