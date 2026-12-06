package com.yris.cowatch.room;

import static org.assertj.core.api.Assertions.assertThat;

import com.yris.cowatch.DatabaseCleaner;
import com.yris.cowatch.TestcontainersConfiguration;
import com.yris.cowatch.testsupport.CapturedLogs;
import com.yris.cowatch.testsupport.RawHttp;
import io.micrometer.core.instrument.Meter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Tag;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.core.StringRedisTemplate;

/**
 * 로비 쿼리·폼 본문의 퍼센트 인코딩이 깨졌을 때 — 5xx가 아닌 응답으로 끝나고 검색어·커서 원문이 앱 로그와 지표로 새지 않는지.
 *
 * <p>실제 서버 포트로 본다. 이 실패는 서블릿 컨테이너가 쿼리를 해석할 때 나므로 MockMvc로는 재현되지 않는다. 값은 로그에 우연히 섞일 수 없는 모양으로 고른다.
 *
 * <p>기본 프로파일로 뜬다 — 빈 로비로도 깨진 쿼리의 응답과 로그·지표를 볼 수 있다.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(TestcontainersConfiguration.class)
class LobbyUnparsableQueryIntegrationTest {

  private static final String CANARY = "CANARYq7x";

  @LocalServerPort int port;
  @Autowired DatabaseCleaner databaseCleaner;
  @Autowired StringRedisTemplate redis;
  @Autowired MeterRegistry meters;

  @BeforeEach
  void resetRooms() {
    databaseCleaner.clear();
    redis.execute(
        (RedisCallback<Object>)
            connection -> {
              connection.serverCommands().flushAll();
              return null;
            });
  }

  @Test
  @DisplayName("검색어의 퍼센트 인코딩이 깨지면 400 invalid-request·no-store이고 검색어가 본문·로그·지표에 없다")
  void brokenTitleEncodingLeaksNothing() {
    try (CapturedLogs logs = CapturedLogs.root()) {
      RawHttp.Response response =
          RawHttp.get(port, "/v1/visitors/rooms?title=%EC%A7%84" + CANARY + "%zz");

      assertThat(response.status()).isEqualTo(400);
      assertThat(response.headers().get("cache-control")).isEqualTo("no-store");
      assertThat(response.body())
          .contains("\"type\":\"invalid-request\"")
          .doesNotContain(CANARY)
          .doesNotContain("title=");
      assertThat(logs.fullTexts())
          .allSatisfy(
              text ->
                  assertThat(text)
                      .doesNotContain(CANARY)
                      .doesNotContain("Parameter [")
                      .doesNotContain("[title]"));
      assertThat(logs.errors()).isEmpty();
    }
    assertThat(meterTagValues()).noneMatch(value -> value.contains(CANARY));
  }

  @Test
  @DisplayName("커서의 퍼센트 값이 16진수가 아니면 같은 400이고 커서 이름·값이 로그에 없다")
  void brokenCursorEncodingLeaksNothing() {
    try (CapturedLogs logs = CapturedLogs.root()) {
      RawHttp.Response response = RawHttp.get(port, "/v1/visitors/rooms?cursor=%GG" + CANARY);

      assertThat(response.status()).isEqualTo(400);
      assertThat(response.headers().get("cache-control")).isEqualTo("no-store");
      assertThat(response.body()).contains("\"type\":\"invalid-request\"").doesNotContain(CANARY);
      assertThat(logs.fullTexts())
          .allSatisfy(
              text ->
                  assertThat(text)
                      .doesNotContain(CANARY)
                      .doesNotContain("Parameter [")
                      .doesNotContain("[cursor]"));
      assertThat(logs.errors()).isEmpty();
    }
  }

  @ParameterizedTest(name = "{0}")
  @ValueSource(strings = {"PUT", "PATCH", "DELETE"})
  @DisplayName("인코딩이 깨진 폼 본문을 보내도 5xx가 아니고 ERROR 로그와 값이 남지 않는다")
  void brokenFormBodyLeaksNothing(String method) {
    try (CapturedLogs logs = CapturedLogs.root()) {
      RawHttp.Response response =
          RawHttp.send(
              port,
              method,
              "/v1/visitors/rooms",
              "title=" + CANARY + "%zz",
              "Content-Type: application/x-www-form-urlencoded");

      // 목록은 GET만 받는다 — 본문을 해석하지 않고 메서드 판정으로 끝난다.
      assertThat(response.status()).isEqualTo(405);
      assertThat(response.headers().get("cache-control")).isEqualTo("no-store");
      assertThat(response.body()).doesNotContain(CANARY);
      assertThat(logs.fullTexts()).allSatisfy(text -> assertThat(text).doesNotContain(CANARY));
      assertThat(logs.errors()).isEmpty();
    }
  }

  @Test
  @DisplayName("정상 인코딩된 퍼센트 기호가 든 검색어는 200이다")
  void encodedPercentSignInTitleIsAccepted() {
    RawHttp.Response response = RawHttp.get(port, "/v1/visitors/rooms?title=%25zz");

    assertThat(response.status()).isEqualTo(200);
  }

  private List<String> meterTagValues() {
    return meters.getMeters().stream()
        .map(Meter::getId)
        .flatMap(id -> id.getTags().stream())
        .map(Tag::getValue)
        .toList();
  }
}
