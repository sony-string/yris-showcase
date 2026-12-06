package com.yris.cowatch.common;

import static org.assertj.core.api.Assertions.assertThat;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.classic.spi.ThrowableProxyUtil;
import ch.qos.logback.core.read.ListAppender;
import com.yris.cowatch.DatabaseCleaner;
import com.yris.cowatch.TestcontainersConfiguration;
import com.yris.cowatch.common.stub.FixedCatalogTestConfiguration;
import com.yris.cowatch.testsupport.RawHttp;
import com.yris.cowatch.testsupport.TestTokens;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 해석할 수 없는 쿼리 문자열과 폼 본문 — 깨진 퍼센트 인코딩이 5xx가 아닌 응답으로 끝나고, 보낸 값과 파라미터 이름이 로그 어디에도 남지 않는가.
 *
 * <p>실제 서버 포트로 본다. 이 실패는 서블릿 컨테이너가 파라미터를 처음 해석할 때 나므로 MockMvc로는 재현되지 않는다. 파라미터를 읽는 엔드포인트는 도메인마다
 * 다르니, 읽는 방식 둘(낱개 파라미터·레코드 바인딩)을 가진 시험용 컨트롤러를 세워 공통 처리기가 어느 방식에도 걸리는지 본다.
 *
 * <p>기본 프로파일로 뜬다 — 고정 방이 없어 방은 REST로 만든다. core 내부 주소는 닫힌 포트로 돌려 닉네임 조회가 곧바로 실패하게 한다(닉네임은 null). 방의
 * 작품(A1)은 가짜 작품 조회({@link FixedCatalogTestConfiguration})로 준다 — 기본 프로파일의 작품 조회는 작품 표를 읽어 A1이 없다.
 */
@SpringBootTest(
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = "yris.core.internal-base-url=http://127.0.0.1:1")
@Import({
  TestcontainersConfiguration.class,
  FixedCatalogTestConfiguration.class,
  UnparsableQueryIntegrationTest.QueryProbeController.class
})
class UnparsableQueryIntegrationTest {

  /** 로그에 남으면 안 되는 값 — 다른 어떤 로그에도 우연히 나오지 않을 문자열. */
  private static final String CANARY = "CANARYq7x";

  /** 로그에 남으면 안 되는 파라미터 이름. */
  private static final String PARAM = "probeTerm";

  /** 요청을 보내는 사용자 — 기본 프로파일에는 고정 사용자가 없어 테스트가 정한다. */
  private static final UUID USER = UUID.fromString("00000000-0000-7000-8000-00000000c7a1");

  @LocalServerPort int port;
  @Autowired DatabaseCleaner databaseCleaner;
  @Autowired StringRedisTemplate redis;

  private final ListAppender<ILoggingEvent> appender = new ListAppender<>();
  private final Logger root = (Logger) LoggerFactory.getLogger(Logger.ROOT_LOGGER_NAME);

  @BeforeEach
  void captureAllLogs() {
    appender.list = new CopyOnWriteArrayList<>();
    appender.start();
    root.addAppender(appender);
  }

  @AfterEach
  void releaseLogs() {
    root.detachAppender(appender);
  }

  @ParameterizedTest(name = "{0}")
  @ValueSource(strings = {"/test-probe/param", "/test-probe/record"})
  @DisplayName("깨진 퍼센트 인코딩 쿼리는 400 invalid-request이고 값과 파라미터 이름이 본문·로그에 없다")
  void brokenPercentEncodingIsInvalidRequest(String path) {
    RawHttp.Response response =
        RawHttp.get(port, path + "?" + PARAM + "=%EC%A7%84" + CANARY + "%zz");

    assertThat(response.status()).isEqualTo(400);
    assertThat(response.headers().get("content-type")).startsWith("application/problem+json");
    assertThat(response.body())
        .contains("\"type\":\"invalid-request\"")
        .doesNotContain(CANARY)
        .doesNotContain(PARAM);
    assertThat(logTexts()).noneMatch(text -> text.contains(CANARY) || text.contains(PARAM));
    assertThat(logTexts())
        .anyMatch(text -> text.contains("org.apache.tomcat.util.http.InvalidParameterException"));
  }

  @Test
  @DisplayName("16진수가 아닌 퍼센트 값도 같은 400이다")
  void nonHexEscapeIsInvalidRequest() {
    RawHttp.Response response = RawHttp.get(port, "/test-probe/param?" + PARAM + "=%GG");

    assertThat(response.status()).isEqualTo(400);
    assertThat(response.body()).contains("\"type\":\"invalid-request\"");
  }

  @Test
  @DisplayName("파라미터를 읽지 않는 경로는 깨진 쿼리가 붙어도 그대로 200이다")
  void pathThatReadsNoParameterIsUnaffected() {
    databaseCleaner.clear();
    redis.execute(
        (RedisCallback<Object>)
            connection -> {
              connection.serverCommands().flushAll();
              return null;
            });
    RawHttp.Response created =
        RawHttp.send(
            port,
            "POST",
            "/v1/rooms",
            """
            {"title": "깨진 쿼리", "visibility": "PUBLIC", "cowatchTitleId": 17,
             "episodeRange": {"startCowatchEpisodeId": 4127, "endCowatchEpisodeId": 4138}}
            """,
            "Content-Type: application/json",
            "Authorization: Bearer " + TestTokens.access(USER));
    assertThat(created.status()).isEqualTo(200);
    String roomId = created.body().replaceAll(".*\"roomId\":\"(r_[0-9a-f]{32})\".*", "$1");

    RawHttp.Response response =
        RawHttp.get(
            port,
            "/v1/rooms/" + roomId + "?x=%zz",
            "Authorization: Bearer " + TestTokens.access(USER));

    assertThat(response.status()).isEqualTo(200);
  }

  @Test
  @DisplayName("정상 인코딩된 퍼센트 기호는 값으로 받는다")
  void encodedPercentSignIsAccepted() {
    RawHttp.Response response = RawHttp.get(port, "/test-probe/param?" + PARAM + "=%25zz");

    assertThat(response.status()).isEqualTo(200);
    assertThat(response.body()).isEqualTo("%zz");
  }

  @ParameterizedTest(name = "{0}")
  @ValueSource(strings = {"PUT", "PATCH", "DELETE"})
  @DisplayName("인코딩이 깨진 폼 본문은 해석하지 않는다 — 5xx가 아니고 ERROR 로그와 값이 남지 않는다")
  void brokenFormBodyIsNeverParsed(String method) {
    RawHttp.Response response =
        RawHttp.send(
            port,
            method,
            "/v1/rooms",
            PARAM + "=" + CANARY + "%zz",
            "Content-Type: application/x-www-form-urlencoded");

    assertThat(response.status()).isEqualTo(405);
    assertThat(response.body()).doesNotContain(CANARY);
    assertThat(errorLogs()).isEmpty();
    assertThat(logTexts()).noneMatch(text -> text.contains(CANARY) || text.contains(PARAM));
  }

  @Test
  @DisplayName("POST의 깨진 폼 본문은 쿼리와 같은 400 invalid-request이고 ERROR 로그와 값이 남지 않는다")
  void brokenFormBodyOnPostIsInvalidRequest() {
    RawHttp.Response response =
        RawHttp.send(
            port,
            "POST",
            "/v1/rooms",
            PARAM + "=" + CANARY + "%zz",
            "Content-Type: application/x-www-form-urlencoded",
            "Authorization: Bearer " + TestTokens.access(USER));

    // POST 폼 본문은 서블릿 컨테이너가 파라미터로 해석한다 — 본문을 읽으려는 순간 쿼리와 같은 해석 실패가 난다.
    assertThat(response.status()).isEqualTo(400);
    assertThat(response.body()).contains("\"type\":\"invalid-request\"").doesNotContain(CANARY);
    assertThat(errorLogs()).isEmpty();
    assertThat(logTexts()).noneMatch(text -> text.contains(CANARY) || text.contains(PARAM));
  }

  private List<String> errorLogs() {
    return appender.list.stream()
        .filter(event -> event.getLevel() == Level.ERROR)
        .map(ILoggingEvent::getFormattedMessage)
        .toList();
  }

  /** 이벤트마다 메시지와 예외 스택을 이어 붙인 전문. */
  private List<String> logTexts() {
    return appender.list.stream()
        .map(
            event ->
                event.getLoggerName()
                    + " "
                    + event.getFormattedMessage()
                    + (event.getThrowableProxy() == null
                        ? ""
                        : ThrowableProxyUtil.asString(event.getThrowableProxy())))
        .toList();
  }

  /** 파라미터를 읽는 두 방식 — 낱개 파라미터와 레코드 바인딩. */
  @RestController
  static class QueryProbeController {

    record ProbeRequest(String probeTerm) {}

    @GetMapping("/test-probe/param")
    String param(@RequestParam(required = false) String probeTerm) {
      return probeTerm;
    }

    @GetMapping("/test-probe/record")
    String record(ProbeRequest request) {
      return request.probeTerm();
    }
  }
}
