package com.yris.admin.cowatchbot.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.headerDoesNotExist;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withException;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;

import java.net.ConnectException;
import java.net.http.HttpConnectTimeoutException;
import java.net.http.HttpTimeoutException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.regex.Pattern;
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
import org.springframework.test.web.client.ResponseCreator;
import org.springframework.web.client.RestClient;

/** core 시스템 계정 첫 RT 클라이언트(SPEC-FDH-336-admin-be §3.5) — 케이스 55·56·58. */
@ExtendWith(OutputCaptureExtension.class)
class HttpCoreSystemTokenClientTest {

  private static final String BASE = "http://core-internal.local:8081";
  private static final UUID A = UUID.fromString("0199A4E7-7C3B-7D21-9F40-2B6C1E8A5D07");
  private static final String PATH =
      "/v1/internal/system-accounts/0199a4e7-7c3b-7d21-9f40-2b6c1e8a5d07/refresh-tokens";
  private static final String RT1 = "eyJhbGciOiJIUzI1NiJ9.rt1-payload.rt1-sig";

  private MockRestServiceServer server;

  private HttpCoreSystemTokenClient client() {
    RestClient.Builder builder = RestClient.builder().baseUrl(BASE);
    server = MockRestServiceServer.bindTo(builder).build();
    return new HttpCoreSystemTokenClient(builder.build());
  }

  /** 응답 하나를 정해 한 번 부르고, 요청이 정확히 1건이었는지 확인한다(다시 시도 없음). */
  private SystemTokenOutcome issueWith(ResponseCreator response) {
    HttpCoreSystemTokenClient client = client();
    server.expect(requestTo(BASE + PATH)).andRespond(response);
    SystemTokenOutcome outcome = client.issue(A);
    server.verify();
    return outcome;
  }

  private static ResponseCreator json(HttpStatus status, String body) {
    return withStatus(status).contentType(MediaType.APPLICATION_JSON).body(body);
  }

  @Test
  @DisplayName(
      "케이스 55 — POST …/system-accounts/<소문자 uid>/refresh-tokens 1건 · 본문 없음 · Accept JSON · 인증 헤더 없음")
  void requestShape() {
    assertThat(callWithRequestShapeChecks()).isEqualTo(new SystemTokenOutcome.Issued(RT1));
  }

  /** 케이스 55 의 요청 모양 단정을 건 호출 한 번 — 케이스 58 도 이 호출을 로그 대상에 넣는다. */
  private SystemTokenOutcome callWithRequestShapeChecks() {
    HttpCoreSystemTokenClient client = client();
    server
        .expect(requestTo(BASE + PATH))
        .andExpect(method(HttpMethod.POST))
        .andExpect(header(HttpHeaders.ACCEPT, MediaType.APPLICATION_JSON_VALUE))
        .andExpect(headerDoesNotExist(HttpHeaders.COOKIE))
        .andExpect(headerDoesNotExist(HttpHeaders.AUTHORIZATION))
        .andExpect(headerDoesNotExist(HttpHeaders.ORIGIN))
        .andExpect(
            request -> assertThat(((MockClientHttpRequest) request).getBodyAsString()).isEmpty())
        .andRespond(
            json(HttpStatus.OK, "{\"refreshToken\":\"%s\",\"expiresAt\":\"x\"}".formatted(RT1)));

    SystemTokenOutcome outcome = client.issue(A);

    server.verify();
    return outcome;
  }

  /**
   * §3.5 표의 행 하나.
   *
   * @param loggedStatus 로그 {@code status=} 칸 — 응답이 왔으면 상태 코드, 예외면 {@code -}
   */
  private record Row(
      String name,
      Supplier<ResponseCreator> response,
      SystemTokenOutcome expected,
      String loggedStatus) {}

  /** 케이스 56 — §3.5 표의 행 전부(SPEC 의 입력 목록 순서). */
  private static List<Row> rows() {
    SystemTokenOutcome unavailable200 = new SystemTokenOutcome.Unavailable("200");
    return List.of(
        new Row(
            "200 정상",
            () -> json(HttpStatus.OK, "{\"refreshToken\":\"%s\"}".formatted(RT1)),
            new SystemTokenOutcome.Issued(RT1),
            "200"),
        new Row(
            "200 refreshToken 없음",
            () -> json(HttpStatus.OK, "{\"expiresAt\":\"2026-11-07T00:00:00Z\"}"),
            unavailable200,
            "200"),
        new Row(
            "200 refreshToken null",
            () -> json(HttpStatus.OK, "{\"refreshToken\":null}"),
            unavailable200,
            "200"),
        new Row(
            "200 refreshToken \"\"",
            () -> json(HttpStatus.OK, "{\"refreshToken\":\"\"}"),
            unavailable200,
            "200"),
        new Row(
            "200 refreshToken 숫자",
            () -> json(HttpStatus.OK, "{\"refreshToken\":3}"),
            unavailable200,
            "200"),
        new Row(
            "200 깨진 JSON", () -> json(HttpStatus.OK, "{\"refreshToken\":"), unavailable200, "200"),
        new Row(
            "404 system-account-not-found",
            () -> json(HttpStatus.NOT_FOUND, "{\"type\":\"system-account-not-found\"}"),
            new SystemTokenOutcome.AccountGone(),
            "404"),
        new Row(
            "404 x/system-account-not-found",
            () -> json(HttpStatus.NOT_FOUND, "{\"type\":\"x/system-account-not-found\"}"),
            new SystemTokenOutcome.Unavailable("404"),
            "404"),
        new Row(
            "404 type 없음",
            () -> json(HttpStatus.NOT_FOUND, "{\"title\":\"Not Found\",\"status\":404}"),
            new SystemTokenOutcome.Unavailable("404"),
            "404"),
        new Row(
            "400",
            () -> json(HttpStatus.BAD_REQUEST, "{\"type\":\"invalid-request\"}"),
            new SystemTokenOutcome.Unavailable("400"),
            "400"),
        new Row(
            "500",
            () -> json(HttpStatus.INTERNAL_SERVER_ERROR, "{\"type\":\"internal-error\"}"),
            new SystemTokenOutcome.Unavailable("500"),
            "500"),
        new Row(
            "503",
            () -> json(HttpStatus.SERVICE_UNAVAILABLE, "{}"),
            new SystemTokenOutcome.Unavailable("503"),
            "503"),
        new Row(
            "302",
            () -> withStatus(HttpStatus.FOUND).header(HttpHeaders.LOCATION, BASE + "/elsewhere"),
            new SystemTokenOutcome.Unavailable("302"),
            "302"),
        new Row(
            "연결 거부",
            () -> withException(new ConnectException("connection refused")),
            new SystemTokenOutcome.Unavailable("ConnectException"),
            "-"),
        new Row(
            "연결 시간 초과",
            () -> withException(new HttpConnectTimeoutException("connect timed out")),
            new SystemTokenOutcome.Unavailable("HttpConnectTimeoutException"),
            "-"),
        new Row(
            "읽기 시간 초과",
            () -> withException(new HttpTimeoutException("request timed out")),
            new SystemTokenOutcome.Unavailable("HttpTimeoutException"),
            "-"));
  }

  @Test
  @DisplayName("케이스 56 — §3.5 표의 행마다 그 갈래 · 요청 1건씩(다시 시도 없음)")
  void classifiesEveryRow() {
    for (Row row : rows()) {
      assertThat(issueWith(row.response().get())).as(row.name()).isEqualTo(row.expected());
    }
  }

  @Test
  @DisplayName(
      "케이스 58 — 55·56 의 호출 전부: 호출마다 INFO 1줄, 경로·갈래·상태·ms 만 · rt1 없음 · Issued.toString 에 rt1 없음")
  void logsOnlyPathOutcomeStatusAndMs(CapturedOutput output) {
    List<String> expected = new ArrayList<>();
    callWithRequestShapeChecks();
    expected.add("Issued status=200");
    for (Row row : rows()) {
      issueWith(row.response().get());
      expected.add(row.expected().getClass().getSimpleName() + " status=" + row.loggedStatus());
    }

    List<String> lines =
        output.getAll().lines().filter(line -> line.contains("HttpCoreSystemTokenClient")).toList();
    assertThat(lines).hasSize(expected.size());
    Pattern message =
        Pattern.compile(
            "core 첫 RT — POST "
                + Pattern.quote(PATH)
                + " outcome=(Issued|AccountGone|Unavailable) status=(\\d{3}|-) elapsedMs=\\d+");
    for (int i = 0; i < lines.size(); i++) {
      String line = lines.get(i);
      assertThat(line).as(line).contains(" INFO ");
      String body = line.substring(line.indexOf("core 첫 RT"));
      assertThat(body).as(line).matches(message);
      assertThat(body).as(line).contains("outcome=" + expected.get(i));
    }
    assertThat(output.getAll()).doesNotContain(RT1).doesNotContain("rt1-payload");
    assertThat(new SystemTokenOutcome.Issued(RT1).toString()).doesNotContain(RT1);
  }

  @Test
  @DisplayName("케이스 56 보강 — 200 인데 본문이 비었거나 최상위가 객체가 아니면 Unavailable")
  void nonObjectBody() {
    assertThat(HttpCoreSystemTokenClient.classify(200, null))
        .isEqualTo(new SystemTokenOutcome.Unavailable("200"));
    assertThat(HttpCoreSystemTokenClient.classify(200, "[\"" + RT1 + "\"]"))
        .isEqualTo(new SystemTokenOutcome.Unavailable("200"));
  }
}
