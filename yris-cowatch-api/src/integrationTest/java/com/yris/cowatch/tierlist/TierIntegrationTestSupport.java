package com.yris.cowatch.tierlist;

import static org.assertj.core.api.Assertions.assertThat;

import com.yris.cowatch.TestcontainersConfiguration;
import com.yris.cowatch.testsupport.TestTokens;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 티어표 REST 통합 테스트 공통 — stub 프로파일 + Testcontainers, 실제 HTTP로 부른다. 테스트마다 티어표 표 여섯과 Redis를 비운다(레이트리밋
 * 버킷도 함께 비워진다).
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("stub")
@Import(TestcontainersConfiguration.class)
abstract class TierIntegrationTestSupport {

  static final JsonMapper JSON = JsonMapper.builder().build();

  @LocalServerPort int port;
  @Autowired JdbcTemplate jdbc;
  @Autowired StringRedisTemplate redis;

  private final HttpClient http = HttpClient.newHttpClient();
  private int sortOrder;

  @BeforeEach
  void clearTier() {
    jdbc.update(
        "TRUNCATE tier_comment_report, tier_comment, tier_board_like, tier_placement, tier_board,"
            + " tier_item RESTART IDENTITY CASCADE");
    redis.execute(
        (RedisCallback<Object>)
            connection -> {
              connection.serverCommands().flushAll();
              return null;
            });
  }

  /** 작품 풀에 작품 하나를 넣는다 — 넣은 순서가 작품 풀 순서다. */
  long item(String title, String status) {
    return jdbc.queryForObject(
        "INSERT INTO tier_item (title, poster_asset_key, status, sort_order) VALUES (?, ?, ?, ?)"
            + " RETURNING id",
        Long.class,
        title,
        "posters/" + title + ".jpg",
        status,
        ++sortOrder);
  }

  /**
   * @param visitor {@code X-Yris-Visitor-Id} — null이면 싣지 않는다
   * @param member 회원 토큰의 사용자 — null이면 싣지 않는다
   */
  HttpResponse<String> call(String method, String path, String json, UUID visitor, UUID member)
      throws Exception {
    return send(
        method, path, json, visitor, member == null ? null : "Bearer " + TestTokens.access(member));
  }

  /**
   * @param authorization {@code Authorization} 값 그대로 — null이면 싣지 않는다
   */
  HttpResponse<String> send(
      String method, String path, String json, UUID visitor, String authorization)
      throws Exception {
    HttpRequest.Builder request =
        HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
            .header("Content-Type", "application/json")
            .method(
                method,
                json == null
                    ? HttpRequest.BodyPublishers.noBody()
                    : HttpRequest.BodyPublishers.ofString(json));
    if (visitor != null) {
      request.header("X-Yris-Visitor-Id", visitor.toString());
    }
    if (authorization != null) {
      request.header("Authorization", authorization);
    }
    return http.send(request.build(), HttpResponse.BodyHandlers.ofString());
  }

  String createBoard(UUID owner, String title) throws Exception {
    HttpResponse<String> created =
        call("POST", "/v1/tier-boards", "{\"title\":\"" + title + "\"}", owner, null);
    assertThat(created.statusCode()).as(created.body()).isEqualTo(200);
    return json(created.body()).get("boardId").asString();
  }

  static JsonNode json(String body) {
    return JSON.readTree(body);
  }

  /** 200을 확인하고 본문을 돌려준다. */
  static JsonNode ok(HttpResponse<String> response) {
    assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
    return json(response.body());
  }

  /** 오류 상태·슬러그를 확인한다. */
  static JsonNode problem(HttpResponse<String> response, int status, String type) {
    assertThat(response.statusCode()).as(response.body()).isEqualTo(status);
    JsonNode body = json(response.body());
    assertThat(body.get("type").asString()).isEqualTo(type);
    return body;
  }

  long boardRowId(String boardId) {
    return jdbc.queryForObject(
        "SELECT id FROM tier_board WHERE board_uid = ?", Long.class, boardId);
  }

  /** 회원 토큰과 함께 티어표를 만든다. */
  String createMemberBoard(UUID visitor, UUID member, String title) throws Exception {
    return ok(call("POST", "/v1/tier-boards", "{\"title\":\"" + title + "\"}", visitor, member))
        .get("boardId")
        .asString();
  }

  /**
   * @return 그 티어표의 주인 계정 — 비어 있으면 null
   */
  UUID ownerMember(String boardId) {
    return jdbc.queryForObject(
        "SELECT owner_member_id FROM tier_board WHERE board_uid = ?", UUID.class, boardId);
  }
}
