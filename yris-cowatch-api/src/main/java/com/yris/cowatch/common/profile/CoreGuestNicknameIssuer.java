package com.yris.cowatch.common.profile;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Optional;
import java.util.UUID;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpHeaders;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * core 내부 API({@code POST /v1/internal/guest-nicknames})로 비회원의 방 이름을 받는다 — core가 가입·비회원 토큰과 같은 낱말
 * 풀과 언어 규칙으로 짓는다. 비회원의 입장 요청에 실린 {@code Accept-Language}를 그대로 넘긴다.
 *
 * <p>입장 요청 스레드가 기다린다. 비회원이 처음 들어오는 방에서만 부르므로 연결 100ms·응답 500ms로 프로필 조회보다 넉넉히 두고, 다시 시도하지 않는다. 실패는 빈
 * 값으로 돌려준다 — 입장은 실패시키지 않는다.
 */
@Slf4j
@Component
@Profile("!stub")
@EnableConfigurationProperties(CoreProperties.class)
public class CoreGuestNicknameIssuer implements GuestNicknameIssuer {

  static final Duration CONNECT_TIMEOUT = Duration.ofMillis(100);
  static final Duration READ_TIMEOUT = Duration.ofMillis(500);

  /** 넘기는 {@code Accept-Language} 길이 상한 — 넘으면 넘기지 않는다(영어로 발급). */
  static final int ACCEPT_LANGUAGE_MAX = 256;

  private final URI uri;
  private final HttpClient client;
  private final JsonMapper jsonMapper;

  public CoreGuestNicknameIssuer(CoreProperties core, JsonMapper jsonMapper) {
    String base = core.internalBaseUrl();
    this.uri =
        URI.create(
            (base.endsWith("/") ? base.substring(0, base.length() - 1) : base)
                + "/v1/internal/guest-nicknames");
    this.client = HttpClient.newBuilder().connectTimeout(CONNECT_TIMEOUT).build();
    this.jsonMapper = jsonMapper;
  }

  @Override
  public Optional<DisplayName> issue(UUID guestId, String acceptLanguage) {
    try {
      HttpRequest.Builder request =
          HttpRequest.newBuilder(uri)
              .timeout(READ_TIMEOUT)
              .header(HttpHeaders.ACCEPT, "application/json")
              .POST(HttpRequest.BodyPublishers.noBody());
      if (acceptLanguage != null
          && !acceptLanguage.isBlank()
          && acceptLanguage.length() <= ACCEPT_LANGUAGE_MAX) {
        request.header(HttpHeaders.ACCEPT_LANGUAGE, acceptLanguage);
      }
      HttpResponse<String> response =
          client.send(request.build(), HttpResponse.BodyHandlers.ofString());
      if (response.statusCode() != 200) {
        return failed("status-" + response.statusCode());
      }
      JsonNode body = jsonMapper.readTree(response.body());
      String nickname = text(body, "nickname");
      String nicknameCode = text(body, "nicknameCode");
      if (nickname == null || nicknameCode == null) {
        return failed("malformed");
      }
      return Optional.of(new DisplayName(guestId, nickname, nicknameCode));
    } catch (IOException | InterruptedException | RuntimeException e) {
      if (e instanceof InterruptedException) {
        Thread.currentThread().interrupt();
      }
      return failed(e.getClass().getName());
    }
  }

  private static Optional<DisplayName> failed(String cause) {
    log.atWarn().setMessage("guest.room-name.issue-failed").addKeyValue("cause", cause).log();
    return Optional.empty();
  }

  private static String text(JsonNode node, String field) {
    JsonNode value = node == null ? null : node.get(field);
    return value == null || !value.isString() ? null : value.asString();
  }
}
