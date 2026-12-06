package com.yris.cowatch.discord.service;

import com.yris.cowatch.common.catalog.AnimeTitle;
import com.yris.cowatch.common.catalog.OttProvider;
import com.yris.cowatch.common.room.EpisodeRef;
import jakarta.annotation.PreDestroy;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 디스코드 서버 이벤트 만들기·지우기(SPEC-FDH-404 §3)와 채널 메시지 보내기(공개방 생성 알림) — 봇 토큰으로 REST v10을 부른다. 게이트웨이에 붙지
 * 않는다.
 *
 * <p>이벤트는 외부(장소) 이벤트다. 장소는 웹 같이보기 화면이고, 시작·끝 시각에 디스코드가 상태를 스스로 바꾼다. 호출마다 제한 시간 5초이고 다시 하지 않는다 — 다시
 * 하기는 다음 회차가 한다. 토큰·서버 ID가 비면(로컬·테스트) HTTP 클라이언트를 만들지 않는다. 그때는 맞추기 작업이 뜨지 않아 부르는 쪽이 없다.
 *
 * <p>이벤트 이름과 공개방 알림 글에는 OTT 이름({@link #ottName})이 들어간다(SPEC-FDH-409-cowatch-api §3.12, SD-38).
 */
@Service
public class DiscordEventClient {

  static final Duration TIMEOUT = Duration.ofSeconds(5);

  /** 디스코드 이벤트 이름 상한(글자). */
  static final int NAME_LIMIT = 100;

  static final String DESCRIPTION = "Yris 같이보기 편성 — 시작 시각에 같이보기 화면에서 방이 열립니다.";

  private static final String USER_AGENT = "DiscordBot (https://yris.live, 1)";

  /** 응답 몸통을 실패 사유에 실을 때의 상한(글자). */
  private static final int BODY_IN_CAUSE = 200;

  /** 외부 이벤트·서버 전용 공개 범위. */
  private static final int ENTITY_TYPE_EXTERNAL = 3;

  private static final int PRIVACY_GUILD_ONLY = 2;

  private final String apiBaseUrl;
  private final String eventsUrl;
  private final String authorization;
  private final String location;
  private final JsonMapper jsonMapper;
  private final HttpClient http;

  public DiscordEventClient(
      DiscordProperties properties,
      @Value("${yris.web-page.base-url}") String webBaseUrl,
      JsonMapper jsonMapper) {
    this.apiBaseUrl = stripSlash(properties.apiBaseUrl());
    this.eventsUrl =
        apiBaseUrl
            + "/guilds/"
            + Objects.requireNonNullElse(properties.guildId(), "").strip()
            + "/scheduled-events";
    this.authorization = "Bot " + Objects.requireNonNullElse(properties.botToken(), "").strip();
    this.location = stripSlash(webBaseUrl) + "/cowatch";
    this.jsonMapper = jsonMapper;
    this.http =
        properties.configured() ? HttpClient.newBuilder().connectTimeout(TIMEOUT).build() : null;
  }

  @PreDestroy
  public void shutdown() {
    if (http != null) {
      http.shutdownNow();
    }
  }

  /**
   * 외부 이벤트 하나를 만든다.
   *
   * @return 디스코드 이벤트 ID
   * @throws DiscordCallException 2xx가 아니거나 응답에 ID가 없거나 제한 시간 초과·연결 실패
   * @throws InterruptedException 멈추는 중이다
   */
  public String create(String name, Instant startsAt, Instant endsAt) throws InterruptedException {
    Map<String, Object> body = new LinkedHashMap<>();
    body.put("name", name);
    body.put("description", DESCRIPTION);
    body.put("privacy_level", PRIVACY_GUILD_ONLY);
    body.put("entity_type", ENTITY_TYPE_EXTERNAL);
    body.put("entity_metadata", Map.of("location", location));
    body.put("scheduled_start_time", startsAt.toString());
    body.put("scheduled_end_time", endsAt.toString());
    HttpResponse<String> response =
        send(
            request(URI.create(eventsUrl))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(jsonMapper.writeValueAsString(body)))
                .build());
    if (response.statusCode() / 100 != 2) {
      throw rejected(response);
    }
    JsonNode id;
    try {
      id = jsonMapper.readTree(response.body()).get("id");
    } catch (JacksonException e) {
      throw new DiscordCallException(response.statusCode(), "unreadable response body");
    }
    if (id == null || !id.isString() || id.asString().isBlank()) {
      throw new DiscordCallException(response.statusCode(), "response without event id");
    }
    return id.asString();
  }

  /**
   * 이벤트 하나를 지운다. 이미 없으면(404 — 사람이 디스코드에서 먼저 지움) 지운 것으로 본다.
   *
   * @throws DiscordCallException 204·404·그 밖의 2xx가 아니거나 제한 시간 초과·연결 실패
   * @throws InterruptedException 멈추는 중이다
   */
  public void delete(String eventId) throws InterruptedException {
    HttpResponse<String> response =
        send(request(URI.create(eventsUrl + "/" + eventId)).DELETE().build());
    if (response.statusCode() / 100 != 2 && response.statusCode() != 404) {
      throw rejected(response);
    }
  }

  /**
   * 채널에 메시지 하나를 보낸다. 멘션은 하나도 울리지 않는다({@code allowed_mentions.parse = []}) — 메시지에 회원이 쓴 방제가 실린다.
   *
   * @param message 메시지 몸통({@code content}·{@code embeds}·{@code components} 등). {@code
   *     allowed_mentions}는 여기서 덮어쓴다
   * @throws DiscordCallException 2xx가 아니거나 제한 시간 초과·연결 실패
   * @throws InterruptedException 멈추는 중이다
   */
  public void postMessage(String channelId, Map<String, Object> message)
      throws InterruptedException {
    Map<String, Object> body = new LinkedHashMap<>(message);
    body.put("allowed_mentions", Map.of("parse", List.of()));
    HttpResponse<String> response =
        send(
            request(URI.create(apiBaseUrl + "/channels/" + channelId + "/messages"))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(jsonMapper.writeValueAsString(body)))
                .build());
    if (response.statusCode() / 100 != 2) {
      throw rejected(response);
    }
  }

  private HttpRequest.Builder request(URI uri) {
    return HttpRequest.newBuilder(uri)
        .timeout(TIMEOUT)
        .header("Authorization", authorization)
        .header("User-Agent", USER_AGENT);
  }

  private HttpResponse<String> send(HttpRequest request) throws InterruptedException {
    try {
      return http.send(request, HttpResponse.BodyHandlers.ofString());
    } catch (IOException e) {
      throw new DiscordCallException(null, e.toString());
    }
  }

  private static DiscordCallException rejected(HttpResponse<String> response) {
    String body = Objects.requireNonNullElse(response.body(), "");
    if (body.length() > BODY_IN_CAUSE) {
      body = body.substring(0, BODY_IN_CAUSE);
    }
    return new DiscordCallException(
        response.statusCode(), "status " + response.statusCode() + " " + body);
  }

  /**
   * 이벤트 이름 {@code {작품명} {회차 범위} · {OTT} 같이보기} — 100자를 넘으면 작품명만 잘라 {@code …}를 붙여 100자에 맞춘다. 회차
   * 범위·OTT 이름은 자르지 않는다. 글자는 코드 포인트로 센다.
   *
   * @param provider 편성 OTT
   */
  public static String name(
      AnimeTitle title, EpisodeRef start, EpisodeRef end, OttProvider provider) {
    String range = range(start, end);
    String suffix = (range.isEmpty() ? "" : " " + range) + " · " + ottName(provider) + " 같이보기";
    String anime = animeName(title);
    int room = NAME_LIMIT - suffix.codePointCount(0, suffix.length());
    if (anime.codePointCount(0, anime.length()) > room) {
      anime = anime.substring(0, anime.offsetByCodePoints(0, room - 1)) + "…";
    }
    return anime + suffix;
  }

  /**
   * 회차 범위 — 시작=끝 {@code 1기 3화}, 같은 시즌 {@code 1기 3~4화}, 다른 시즌 {@code 1기 12화~2기 1화}. 시즌 번호가 없으면
   * {@code n기 }를 빼고, 회차 번호가 없으면 통째로 뺀다(빈 문자열).
   */
  static String range(EpisodeRef start, EpisodeRef end) {
    if (start.episode() == null || end.episode() == null) {
      return "";
    }
    if (start.cowatchEpisodeId() == end.cowatchEpisodeId()) {
      return season(start) + start.episode() + "화";
    }
    if (Objects.equals(start.season(), end.season())) {
      return season(start) + start.episode() + "~" + end.episode() + "화";
    }
    return season(start) + start.episode() + "화~" + season(end) + end.episode() + "화";
  }

  private static String season(EpisodeRef ref) {
    return ref.season() == null ? "" : ref.season() + "기 ";
  }

  /** 디스코드 글의 OTT 이름 — 로비 카드와 같은 글자(SD-2). 화면 문구·와이어 칸이 아니다. 새 OTT를 더하면 여기서 컴파일이 깨진다. */
  static String ottName(OttProvider provider) {
    return switch (provider) {
      case NETFLIX -> "넷플릭스";
      case TVING -> "TVING";
      case COUPANG_PLAY -> "쿠팡플레이";
    };
  }

  /** Slack 알림과 같은 규칙 — 한국어, 없으면 영어, 둘 다 없으면 {@code (작품명 없음)}. */
  static String animeName(AnimeTitle title) {
    if (title != null && StringUtils.hasText(title.ko())) {
      return title.ko();
    }
    if (title != null && StringUtils.hasText(title.en())) {
      return title.en();
    }
    return "(작품명 없음)";
  }

  private static String stripSlash(String url) {
    return url.endsWith("/") ? url.substring(0, url.length() - 1) : url;
  }
}
