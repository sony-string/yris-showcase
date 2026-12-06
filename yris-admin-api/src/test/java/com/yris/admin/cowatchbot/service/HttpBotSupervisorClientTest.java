package com.yris.admin.cowatchbot.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.headerDoesNotExist;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withException;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;

import com.yris.admin.common.config.CowatchBotProperties;
import com.yris.admin.cowatchbot.service.BotSupervisorClient.Outcome;
import com.yris.admin.cowatchbot.service.BotSupervisorClient.Reply;
import com.yris.admin.crossdb.cowatch.entity.Provider;
import java.io.IOException;
import java.net.ConnectException;
import java.net.http.HttpTimeoutException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.mock.http.client.MockClientHttpRequest;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.test.web.client.RequestMatcher;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** 감독 REST 클라이언트(SPEC-FDH-307-admin-be §3.6) — 케이스 114~118. */
@ExtendWith(OutputCaptureExtension.class)
class HttpBotSupervisorClientTest {

  private static final String BASE = "http://supervisor.local";
  private static final String TOKEN = "supervisor-token-for-test";
  private static final String RT2 = "rt2-rotated-login-value";
  private static final UUID BOT = UUID.fromString("5f0c2b1e-0000-7000-8000-00000000000f");
  private static final UUID ACCOUNT = UUID.fromString("0199a4e7-0000-7000-8000-000000005d07");
  private static final JsonMapper JSON = JsonMapper.builder().build();

  private static final String BOT_JSON = "{\"botId\":\"%s\"}".formatted(BOT);
  private static final String LIST_OK =
      "{\"instanceId\":\"i-1\",\"startedAt\":\"2026-10-21T08:38:00.000Z\",\"bots\":[%s]}"
          .formatted(BOT_JSON);
  private static final String DETAIL_OK =
      "{\"instanceId\":\"i-1\",\"startedAt\":\"2026-10-21T08:38:00.000Z\",\"bot\":%s,\"records\":[]}"
          .formatted(BOT_JSON);
  private static final String ACCEPTED_OK =
      "{\"instanceId\":\"i-1\",\"bot\":%s}".formatted(BOT_JSON);

  private MockRestServiceServer server;

  private HttpBotSupervisorClient client(String url, String token) {
    RestClient.Builder builder = RestClient.builder().baseUrl(BASE);
    server = MockRestServiceServer.bindTo(builder).build();
    return new HttpBotSupervisorClient(
        builder.build(), new CowatchBotProperties(new CowatchBotProperties.Supervisor(url, token)));
  }

  private HttpBotSupervisorClient client() {
    return client(BASE, TOKEN);
  }

  private static BotSettings settings() {
    return new BotSettings(
        3, 49, 2233, "진격의 거인 정주행", true, 0, BotSettings.WaitNotice.DEFAULT, Provider.NETFLIX);
  }

  private static RequestMatcher bodyKeys(String... keys) {
    return request -> {
      String body = ((MockClientHttpRequest) request).getBodyAsString();
      @SuppressWarnings("unchecked")
      Map<String, Object> parsed = JSON.readValue(body, LinkedHashMap.class);
      assertThat(parsed.keySet()).containsExactly(keys);
    };
  }

  private static RequestMatcher common(HttpMethod httpMethod, String path) {
    return request -> {
      requestTo(BASE + path).match(request);
      method(httpMethod).match(request);
      header(HttpBotSupervisorClient.TOKEN_HEADER, TOKEN).match(request);
      header(HttpHeaders.ACCEPT, MediaType.APPLICATION_JSON_VALUE).match(request);
      headerDoesNotExist(HttpHeaders.ORIGIN).match(request);
    };
  }

  @Test
  @DisplayName("케이스 114 — 7개 경로의 메서드·경로·토큰 헤더, Origin 없음, POST /bots 본문 키")
  void requestShape() {
    HttpBotSupervisorClient client = client();
    server
        .expect(common(HttpMethod.GET, "/bots"))
        .andRespond(withStatus(HttpStatus.OK).body(LIST_OK));
    server
        .expect(common(HttpMethod.GET, "/bots/" + BOT))
        .andRespond(withStatus(HttpStatus.OK).body(DETAIL_OK));
    server
        .expect(common(HttpMethod.POST, "/bots"))
        .andExpect(header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE))
        .andExpect(bodyKeys("userUid", "refreshToken", "settings", "actor"))
        .andExpect(
            request ->
                assertThat(((MockClientHttpRequest) request).getBodyAsString())
                    .contains("\"userUid\":\"" + ACCOUNT + "\"")
                    .contains("\"refreshToken\":\"" + RT2 + "\"")
                    .contains("\"actor\":\"admin-example\"")
                    .contains("\"waitNotice\":{\"leadSec\":120"))
        .andRespond(withStatus(HttpStatus.ACCEPTED).body(ACCEPTED_OK));
    server
        .expect(common(HttpMethod.POST, "/bots/" + BOT + "/start"))
        .andExpect(bodyKeys("refreshToken"))
        .andRespond(withStatus(HttpStatus.ACCEPTED).body(ACCEPTED_OK));
    server
        .expect(common(HttpMethod.POST, "/bots/" + BOT + "/stop"))
        .andExpect(
            request ->
                assertThat(((MockClientHttpRequest) request).getBodyAsString()).isEqualTo("{}"))
        .andRespond(withStatus(HttpStatus.ACCEPTED).body(ACCEPTED_OK));
    server
        .expect(common(HttpMethod.PUT, "/bots/" + BOT + "/settings"))
        .andExpect(bodyKeys("settings", "applyMode", "actor"))
        .andExpect(
            request ->
                assertThat(((MockClientHttpRequest) request).getBodyAsString())
                    .contains("\"applyMode\":null"))
        .andRespond(withStatus(HttpStatus.ACCEPTED).body(ACCEPTED_OK));
    server
        .expect(common(HttpMethod.DELETE, "/bots/" + BOT))
        .andRespond(withStatus(HttpStatus.ACCEPTED).body(ACCEPTED_OK));

    assertThat(client.listBots().outcome()).isEqualTo(Outcome.OK);
    assertThat(client.getBot(BOT).outcome()).isEqualTo(Outcome.OK);
    assertThat(client.createBot(ACCOUNT, RT2, settings(), "admin-example").outcome())
        .isEqualTo(Outcome.OK);
    assertThat(client.startBot(BOT, RT2).outcome()).isEqualTo(Outcome.OK);
    assertThat(client.stopBot(BOT).outcome()).isEqualTo(Outcome.OK);
    assertThat(client.updateSettings(BOT, settings(), null, "admin-example").outcome())
        .isEqualTo(Outcome.OK);
    assertThat(client.deleteBot(BOT).outcome()).isEqualTo(Outcome.OK);
    server.verify();
  }

  @Test
  @DisplayName(
      "편성 봇 추가 — 같은 POST /bots 경로·본문 키, settings 에 schedule(slotId·startsAt·endsAt·joinNoticeText)이 더 실린다")
  void scheduledCreateBody() {
    HttpBotSupervisorClient client = client();
    ScheduledBotSettings settings =
        ScheduledBotSettings.of(
            new BotSettings(
                3,
                49,
                50,
                "[21:00 편성] 진격의 거인 1~2화",
                false,
                0,
                new BotSettings.WaitNotice(60, "", ""),
                Provider.NETFLIX),
            new ScheduledBotSettings.Schedule(
                "0193f7a2-6c1e-7b3d-9a40-1f2e3d4c5b6a",
                "2026-10-28T12:00:00Z",
                "2026-10-28T12:52:00Z",
                "{time}에 시작해요. {remaining} 남았어요. 그대로 기다려 주세요!"));
    server
        .expect(common(HttpMethod.POST, "/bots"))
        .andExpect(bodyKeys("userUid", "refreshToken", "settings", "actor"))
        .andExpect(
            request -> {
              JsonNode body = JSON.readTree(((MockClientHttpRequest) request).getBodyAsString());
              JsonNode sent = body.get("settings");
              assertThat(sent.get("reopenAfterFinal").asBoolean()).isFalse();
              assertThat(sent.get("schedule").toString())
                  .isEqualTo(
                      "{\"slotId\":\"0193f7a2-6c1e-7b3d-9a40-1f2e3d4c5b6a\","
                          + "\"startsAt\":\"2026-10-28T12:00:00Z\","
                          + "\"endsAt\":\"2026-10-28T12:52:00Z\","
                          + "\"joinNoticeText\":\"{time}에 시작해요. {remaining} 남았어요. 그대로 기다려 주세요!\"}");
              assertThat(body.get("actor").asString()).isEqualTo("system:schedule");
            })
        .andRespond(withStatus(HttpStatus.ACCEPTED).body(ACCEPTED_OK));

    assertThat(client.createScheduledBot(ACCOUNT, RT2, settings, "system:schedule").outcome())
        .isEqualTo(Outcome.OK);
    server.verify();
  }

  @Test
  @DisplayName("케이스 114 — 2xx 최상위 칸을 그대로 넘긴다(instanceId·startedAt·bots 순서·bot·records)")
  void parsesTopLevel() {
    HttpBotSupervisorClient client = client();
    server.expect(requestTo(BASE + "/bots")).andRespond(withStatus(HttpStatus.OK).body(LIST_OK));
    server
        .expect(requestTo(BASE + "/bots/" + BOT + "/stop"))
        .andRespond(withStatus(HttpStatus.ACCEPTED).body(ACCEPTED_OK));

    Reply<BotSupervisorClient.BotsPage> list = client.listBots();
    Reply<BotSupervisorClient.Accepted> stop = client.stopBot(BOT);

    assertThat(list.body().instanceId()).isEqualTo("i-1");
    assertThat(list.body().startedAt()).isEqualTo("2026-10-21T08:38:00.000Z");
    assertThat(list.body().bots()).hasSize(1);
    assertThat(list.body().bots().getFirst().get("botId").asString()).isEqualTo(BOT.toString());
    assertThat(stop.body().instanceId()).isEqualTo("i-1");
    assertThat(stop.body().bot().get("botId").asString()).isEqualTo(BOT.toString());
  }

  /** 한 응답을 받았을 때의 갈래와 로그 수준. */
  private record Row(String label, Supplier<Reply<?>> call, Outcome expected, String level) {}

  @Test
  @DisplayName("케이스 115 — §3.6 표의 행마다 갈래와 로그 수준(5xx·연결·시간 초과는 WARN, 약속 밖은 ERROR)")
  void responseBranches(CapturedOutput output) {
    List<Row> rows = new ArrayList<>();
    rows.add(
        row(
            "404 bot-not-found {botId}",
            HttpStatus.NOT_FOUND,
            "bot-not-found",
            c -> c.getBot(BOT),
            Outcome.NOT_FOUND,
            "INFO"));
    rows.add(
        row(
            "409 bot-running start",
            HttpStatus.CONFLICT,
            "bot-running",
            c -> c.startBot(BOT, RT2),
            Outcome.RUNNING,
            "INFO"));
    rows.add(
        row(
            "409 bot-running delete",
            HttpStatus.CONFLICT,
            "bot-running",
            c -> c.deleteBot(BOT),
            Outcome.RUNNING,
            "INFO"));
    rows.add(
        row(
            "409 bot-account-in-use",
            HttpStatus.CONFLICT,
            "bot-account-in-use",
            c -> c.createBot(ACCOUNT, RT2, settings(), "admin-example"),
            Outcome.ACCOUNT_IN_USE,
            "INFO"));
    rows.add(
        row(
            "500 bot-start-failed",
            HttpStatus.INTERNAL_SERVER_ERROR,
            "bot-start-failed",
            c -> c.createBot(ACCOUNT, RT2, settings(), "admin-example"),
            Outcome.UNAVAILABLE,
            "WARN"));
    rows.add(
        row(
            "500 internal-error",
            HttpStatus.INTERNAL_SERVER_ERROR,
            "internal-error",
            HttpBotSupervisorClient::listBots,
            Outcome.UNAVAILABLE,
            "WARN"));
    rows.add(
        row(
            "502",
            HttpStatus.BAD_GATEWAY,
            null,
            HttpBotSupervisorClient::listBots,
            Outcome.UNAVAILABLE,
            "WARN"));
    rows.add(
        row(
            "401",
            HttpStatus.UNAUTHORIZED,
            "unauthenticated",
            HttpBotSupervisorClient::listBots,
            Outcome.UNAVAILABLE,
            "ERROR"));
    rows.add(
        row(
            "400 invalid-request",
            HttpStatus.BAD_REQUEST,
            "invalid-request",
            c -> c.stopBot(BOT),
            Outcome.UNAVAILABLE,
            "ERROR"));
    rows.add(
        row(
            "404 not-found",
            HttpStatus.NOT_FOUND,
            "not-found",
            c -> c.getBot(BOT),
            Outcome.UNAVAILABLE,
            "ERROR"));
    rows.add(
        row(
            "404 bot-not-found on /bots",
            HttpStatus.NOT_FOUND,
            "bot-not-found",
            HttpBotSupervisorClient::listBots,
            Outcome.UNAVAILABLE,
            "ERROR"));
    rows.add(
        row(
            "409 bot-running on stop",
            HttpStatus.CONFLICT,
            "bot-running",
            c -> c.stopBot(BOT),
            Outcome.UNAVAILABLE,
            "ERROR"));
    rows.add(
        row(
            "418",
            HttpStatus.I_AM_A_TEAPOT,
            null,
            HttpBotSupervisorClient::listBots,
            Outcome.UNAVAILABLE,
            "ERROR"));

    for (Row row : rows) {
      int before = output.getAll().length();
      assertThat(row.call().get().outcome()).as(row.label()).isEqualTo(row.expected());
      assertThat(output.getAll().substring(before)).as(row.label()).contains(row.level());
      server.verify();
    }
  }

  @Test
  @DisplayName("케이스 115 — 2xx 인데 깨진 JSON·instanceId 없음·startedAt 시각 아님·bots 아님은 ERROR 「쓸 수 없음」")
  void malformedSuccess(CapturedOutput output) {
    for (String body :
        new String[] {
          "{\"instanceId\":",
          "{\"startedAt\":\"2026-10-21T08:38:00Z\",\"bots\":[]}",
          "{\"instanceId\":\"i\",\"startedAt\":\"yesterday\",\"bots\":[]}",
          "{\"instanceId\":\"i\",\"startedAt\":\"2026-10-21T08:38:00Z\",\"bots\":{}}",
          "[]"
        }) {
      HttpBotSupervisorClient client = client();
      server.expect(requestTo(BASE + "/bots")).andRespond(withStatus(HttpStatus.OK).body(body));
      int before = output.getAll().length();

      assertThat(client.listBots().outcome()).as(body).isEqualTo(Outcome.UNAVAILABLE);
      assertThat(output.getAll().substring(before)).as(body).contains("ERROR");
    }
    HttpBotSupervisorClient client = client();
    server
        .expect(requestTo(BASE + "/bots/" + BOT + "/stop"))
        .andRespond(withStatus(HttpStatus.ACCEPTED).body("{\"instanceId\":\"i\"}"));
    assertThat(client.stopBot(BOT).outcome()).isEqualTo(Outcome.UNAVAILABLE);
  }

  @Test
  @DisplayName("케이스 115 — 연결 실패·읽기 시간 초과는 WARN 「쓸 수 없음」")
  void connectionFailures(CapturedOutput output) {
    for (IOException exception :
        new IOException[] {new ConnectException("refused"), new HttpTimeoutException("timeout")}) {
      HttpBotSupervisorClient client = client();
      server.expect(requestTo(BASE + "/bots")).andRespond(withException(exception));
      int before = output.getAll().length();

      assertThat(client.listBots().outcome()).isEqualTo(Outcome.UNAVAILABLE);
      assertThat(output.getAll().substring(before))
          .contains("WARN")
          .contains(exception.getClass().getSimpleName());
    }
  }

  @Test
  @DisplayName("케이스 116 — 302 는 따라가지 않고 「쓸 수 없음」(ERROR)")
  void redirectIsUnavailable(CapturedOutput output) {
    HttpBotSupervisorClient client = client();
    server
        .expect(requestTo(BASE + "/bots"))
        .andRespond(withStatus(HttpStatus.FOUND).header(HttpHeaders.LOCATION, "http://elsewhere/"));

    assertThat(client.listBots().outcome()).isEqualTo(Outcome.UNAVAILABLE);
    assertThat(output.getAll()).contains("ERROR").contains("status=302");
  }

  @Test
  @DisplayName("케이스 117 — URL 이나 토큰이 비면 요청 0건 · 「쓸 수 없음」")
  void unconfigured() {
    for (String[] config : new String[][] {{"", TOKEN}, {BASE, ""}, {null, null}}) {
      HttpBotSupervisorClient client = client(config[0], config[1]);

      assertThat(client.listBots().outcome()).isEqualTo(Outcome.UNAVAILABLE);
      assertThat(client.createBot(ACCOUNT, RT2, settings(), "admin-example").outcome())
          .isEqualTo(Outcome.UNAVAILABLE);
      server.verify();
    }
  }

  @Test
  @DisplayName("케이스 118 — 로그에 토큰·rt2·요청 본문이 없고 메서드·경로·상태·ms 가 있다")
  void logsCarryNoSecrets(CapturedOutput output) {
    requestShape();
    HttpBotSupervisorClient client = client();
    server
        .expect(requestTo(BASE + "/bots/" + BOT + "/start"))
        .andRespond(
            withStatus(HttpStatus.BAD_GATEWAY).body("{\"type\":\"x\",\"echo\":\"" + RT2 + "\"}"));
    client.startBot(BOT, RT2);

    assertThat(output.getAll())
        .doesNotContain(TOKEN)
        .doesNotContain(RT2)
        .doesNotContain("진격의 거인 정주행")
        .doesNotContain("admin-example")
        .contains("POST /bots/" + BOT + "/start")
        .contains("status=502")
        .contains("elapsedMs=");
  }

  private Row row(
      String label,
      HttpStatus status,
      String slug,
      java.util.function.Function<HttpBotSupervisorClient, Reply<?>> call,
      Outcome expected,
      String level) {
    return new Row(
        label,
        () -> {
          HttpBotSupervisorClient client = client();
          server
              .expect(request -> {})
              .andRespond(
                  withStatus(status)
                      .contentType(MediaType.APPLICATION_JSON)
                      .body(slug == null ? "" : "{\"type\":\"%s\"}".formatted(slug)));
          return call.apply(client);
        },
        expected,
        level);
  }
}
