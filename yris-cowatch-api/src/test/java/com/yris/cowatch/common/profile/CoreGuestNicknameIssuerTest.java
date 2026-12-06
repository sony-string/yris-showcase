package com.yris.cowatch.common.profile;

import static org.assertj.core.api.Assertions.assertThat;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

/** core 비회원 방 이름 발급 호출 — 가짜 core에 POST로 묻고 Accept-Language를 넘기며, 실패는 예외 없이 빈 값이다. */
class CoreGuestNicknameIssuerTest {

  private static final JsonMapper JSON = JsonMapper.builder().build();
  private static final UUID GUEST = UUID.fromString("00000000-0000-7000-8000-0000000000aa");

  private final List<String> languages = new CopyOnWriteArrayList<>();
  private final List<String> methods = new CopyOnWriteArrayList<>();
  private volatile int status = 200;
  private volatile String body = "{\"nickname\":\"졸린고양이\",\"nicknameCode\":\"004213\"}";
  private volatile long delayMillis;
  private HttpServer core;
  private CoreGuestNicknameIssuer issuer;

  @BeforeEach
  void start() throws IOException {
    core = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    core.createContext(
        "/v1/internal/guest-nicknames",
        exchange -> {
          methods.add(exchange.getRequestMethod());
          String language = exchange.getRequestHeaders().getFirst("Accept-Language");
          languages.add(language == null ? "" : language);
          try {
            Thread.sleep(delayMillis);
          } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
          }
          byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
          exchange.sendResponseHeaders(status, bytes.length);
          try (OutputStream out = exchange.getResponseBody()) {
            out.write(bytes);
          }
        });
    core.start();
    issuer =
        new CoreGuestNicknameIssuer(
            new CoreProperties("http://127.0.0.1:" + core.getAddress().getPort() + "/"), JSON);
  }

  @AfterEach
  void stop() {
    core.stop(0);
  }

  @Test
  @DisplayName("POST로 묻고 입장 요청의 Accept-Language를 그대로 넘겨 받은 이름을 그 비회원 번호로 돌려준다")
  void issuesWithLanguage() {
    assertThat(issuer.issue(GUEST, "ko-KR,ko;q=0.9"))
        .contains(new com.yris.cowatch.common.profile.DisplayName(GUEST, "졸린고양이", "004213"));
    assertThat(methods).containsExactly("POST");
    assertThat(languages).containsExactly("ko-KR,ko;q=0.9");
  }

  @Test
  @DisplayName("Accept-Language가 없거나 너무 길면 넘기지 않는다")
  void omitsMissingOrLongLanguage() {
    issuer.issue(GUEST, null);
    issuer.issue(GUEST, "ko,".repeat(100));

    assertThat(languages).containsExactly("", "");
  }

  @Test
  @DisplayName("200이 아니거나 본문이 틀리면 빈 값이다")
  void emptyOnBadResponse() {
    status = 503;
    assertThat(issuer.issue(GUEST, "ko")).isEmpty();

    status = 200;
    body = "{\"nickname\":\"졸린고양이\"}";
    assertThat(issuer.issue(GUEST, "ko")).isEmpty();
  }

  @Test
  @DisplayName("응답 제한 시간(500ms)을 넘기면 빈 값이다")
  void emptyOnTimeout() {
    delayMillis = 1_000;

    assertThat(issuer.issue(GUEST, "ko")).isEmpty();
  }

  @Test
  @DisplayName("core가 닫혀 있으면 빈 값이다")
  void emptyWhenCoreDown() {
    core.stop(0);

    assertThat(issuer.issue(GUEST, "ko")).isEmpty();
  }
}
