package com.yris.cowatch.chat;

import static com.yris.cowatch.common.stub.StubFixtures.U2;
import static com.yris.cowatch.common.stub.StubFixtures.U3;
import static org.assertj.core.api.Assertions.assertThat;

import com.yris.cowatch.TestcontainersConfiguration;
import com.yris.cowatch.testsupport.TestTokens;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 클린챗 설정 REST {@code GET}·{@code PUT /v1/chat/settings/cleanbot} — SPEC-FDH-240-cleanbot-api §4 통합
 * 케이스 28~33. stub 프로파일(테스트 액세스 토큰) + Testcontainers PostgreSQL에 실제 HTTP로 요청한다.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("stub")
@Import(TestcontainersConfiguration.class)
class CleanbotSettingIntegrationTest {

  private static final JsonMapper JSON = JsonMapper.builder().build();
  private static final String PATH = "/v1/chat/settings/cleanbot";

  @LocalServerPort int port;
  @Autowired JdbcTemplate jdbc;

  private final HttpClient http = HttpClient.newHttpClient();

  @BeforeEach
  void clearSettings() {
    jdbc.update("DELETE FROM chat_user_setting");
  }

  @Test
  @DisplayName("28 — 행이 없으면 200 {\"enabled\":true}이고 캐시를 막는다")
  void defaultsToEnabled() throws Exception {
    HttpResponse<String> response = get(U2);

    assertThat(response.statusCode()).isEqualTo(200);
    assertThat(JSON.readTree(response.body())).isEqualTo(JSON.readTree("{\"enabled\":true}"));
    assertThat(response.headers().firstValue("Cache-Control")).hasValue("no-store");
  }

  @Test
  @DisplayName("29 — 끄면 PUT이 요청한 값을 주고, 그 사람의 GET만 false다")
  void turnsOffForOneUser() throws Exception {
    HttpResponse<String> put = put(U2, "{\"enabled\":false}");

    assertThat(put.statusCode()).isEqualTo(200);
    assertThat(JSON.readTree(put.body())).isEqualTo(JSON.readTree("{\"enabled\":false}"));
    assertThat(put.headers().firstValue("Cache-Control")).hasValue("no-store");
    assertThat(enabledOf(get(U2))).isFalse();
    assertThat(enabledOf(get(U3))).isTrue();
    assertThat(
            jdbc.queryForObject(
                "SELECT updated_at IS NOT NULL FROM chat_user_setting WHERE user_id = ?",
                Boolean.class,
                U2))
        .isTrue();
  }

  @Test
  @DisplayName("29 — 껐다가 다시 켜면 true다")
  void turnsBackOn() throws Exception {
    put(U2, "{\"enabled\":false}");

    assertThat(put(U2, "{\"enabled\":true}").statusCode()).isEqualTo(200);
    assertThat(enabledOf(get(U2))).isTrue();
  }

  @Test
  @DisplayName("30 — 같은 값을 두 번 PUT해도 둘 다 200이고 행은 하나다")
  void putIsIdempotent() throws Exception {
    assertThat(put(U2, "{\"enabled\":false}").statusCode()).isEqualTo(200);
    assertThat(put(U2, "{\"enabled\":false}").statusCode()).isEqualTo(200);

    assertThat(rowCount()).isEqualTo(1);
  }

  @ParameterizedTest(name = "본문 {0}")
  @ValueSource(
      strings = {"{}", "{\"enabled\":null}", "{\"enabled\":\"true\"}", "{\"enabled\":1}", "hello"})
  @DisplayName("31 — enabled가 JSON 불리언이 아니면 400 invalid-request이고 행을 만들지 않는다")
  void rejectsNonBoolean(String body) throws Exception {
    HttpResponse<String> response = put(U2, body);

    assertInvalidRequest(response, body);
    assertThat(rowCount()).isZero();
  }

  @Test
  @DisplayName("31 — 본문이 없으면 400 invalid-request이고 행을 만들지 않는다")
  void rejectsMissingBody() throws Exception {
    HttpResponse<String> response =
        send(
            HttpRequest.newBuilder(uri())
                .header("Authorization", "Bearer " + TestTokens.access(U2))
                .header("Content-Type", "application/json")
                .PUT(HttpRequest.BodyPublishers.noBody()));

    assertInvalidRequest(response, "");
    assertThat(rowCount()).isZero();
  }

  @Test
  @DisplayName("31 — 잘못된 본문은 저장된 값을 바꾸지 않는다")
  void keepsStoredValueOnInvalidBody() throws Exception {
    put(U2, "{\"enabled\":false}");

    assertThat(put(U2, "{\"enabled\":\"true\"}").statusCode()).isEqualTo(400);

    assertThat(enabledOf(get(U2))).isFalse();
  }

  @Test
  @DisplayName("32 — 모르는 필드는 무시한다")
  void ignoresUnknownFields() throws Exception {
    HttpResponse<String> response = put(U2, "{\"enabled\":false,\"x\":1}");

    assertThat(response.statusCode()).isEqualTo(200);
    assertThat(JSON.readTree(response.body())).isEqualTo(JSON.readTree("{\"enabled\":false}"));
  }

  @Test
  @DisplayName("33 — 토큰이 없으면 GET·PUT 모두 401 unauthenticated다")
  void requiresToken() throws Exception {
    HttpResponse<String> get = send(HttpRequest.newBuilder(uri()).GET());
    HttpResponse<String> put =
        send(
            HttpRequest.newBuilder(uri())
                .header("Content-Type", "application/json")
                .PUT(HttpRequest.BodyPublishers.ofString("{\"enabled\":false}")));

    for (HttpResponse<String> response : List.of(get, put)) {
      assertThat(response.statusCode()).isEqualTo(401);
      assertThat(JSON.readTree(response.body()).get("type").asString())
          .isEqualTo("unauthenticated");
    }
    assertThat(rowCount()).isZero();
  }

  private void assertInvalidRequest(HttpResponse<String> response, String body) {
    assertThat(response.statusCode()).isEqualTo(400);
    JsonNode problem = JSON.readTree(response.body());
    assertThat(problem.get("type").asString()).isEqualTo("invalid-request");
    if (!body.isEmpty() && problem.has("detail")) {
      assertThat(problem.get("detail").asString()).doesNotContain(body);
    }
  }

  private boolean enabledOf(HttpResponse<String> response) {
    assertThat(response.statusCode()).isEqualTo(200);
    return JSON.readTree(response.body()).get("enabled").asBoolean();
  }

  private int rowCount() {
    return jdbc.queryForObject("SELECT count(*) FROM chat_user_setting", Integer.class);
  }

  private HttpResponse<String> get(UUID userId) throws Exception {
    return send(
        HttpRequest.newBuilder(uri())
            .header("Authorization", "Bearer " + TestTokens.access(userId))
            .GET());
  }

  private HttpResponse<String> put(UUID userId, String body) throws Exception {
    return send(
        HttpRequest.newBuilder(uri())
            .header("Authorization", "Bearer " + TestTokens.access(userId))
            .header("Content-Type", "application/json")
            .PUT(HttpRequest.BodyPublishers.ofString(body)));
  }

  private HttpResponse<String> send(HttpRequest.Builder request) throws Exception {
    return http.send(request.build(), HttpResponse.BodyHandlers.ofString());
  }

  private URI uri() {
    return URI.create("http://localhost:" + port + PATH);
  }
}
