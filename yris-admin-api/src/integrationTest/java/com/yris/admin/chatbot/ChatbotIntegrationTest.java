package com.yris.admin.chatbot;

import static org.assertj.core.api.Assertions.assertThat;

import com.yris.admin.DatabaseCleaner;
import com.yris.admin.TestcontainersConfiguration;
import com.yris.admin.curation.CurationFixtures;
import com.yris.admin.testsupport.AdminAccountFixtures;
import com.yris.admin.testsupport.PostgresWebSpringBootTest;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.context.TestPropertySource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * 챗봇 기록 조회 통합 테스트의 공용 바탕(SPEC-FDH-356-admin-api §4) — 모든 챗봇 IT가 <strong>같은 컨텍스트 하나</strong>를 쓴다.
 *
 * <p>{@code yris_chatbot}은 형제 레포 {@code yris-chatbot-api/migrations/schema.sql}로 선다({@code
 * TestcontainersConfiguration}). 어드민 풀은 읽기 전용이라 픽스처는 컨테이너에 따로 연 쓰기 연결({@link #chatbotDb})로 심는다.
 *
 * <p>풀의 질의 제한은 3초가 아니라 200ms다(케이스 15) — 잠금에 걸린 질의가 3초를 기다리지 않게 한다. 운영 값(3초)이 풀에 실리는지는 {@code
 * DataSourceConfigTest}가 본다.
 */
@PostgresWebSpringBootTest
@TestPropertySource(
    properties =
        "yris.datasource.chatbot.hikari.connection-init-sql=SET statement_timeout = '200ms'")
public abstract class ChatbotIntegrationTest {

  /** 표시 제목이 있는 작품(케이스 2). */
  protected static final long REZERO = 21L;

  protected static final long OTHER_ANIME = 63L;

  @LocalServerPort int port;

  @Autowired protected ObjectMapper objectMapper;
  @Autowired DatabaseCleaner adminCleaner;
  @Autowired DataSource adminDataSource;

  @Autowired
  @Qualifier("coreDataSource")
  DataSource coreDataSource;

  /** 쓰기 연결 — 픽스처와 정리 전용. 어드민의 읽기 전용 풀과 따로다. */
  protected JdbcClient chatbotDb;

  protected DataSource chatbotWritableDataSource;

  JdbcClient coreDb;

  private final HttpClient http = HttpClient.newHttpClient();
  private String session;

  @BeforeEach
  void prepareChatbot() throws Exception {
    chatbotWritableDataSource =
        new DriverManagerDataSource(
            TestcontainersConfiguration.jdbcUrlOf(TestcontainersConfiguration.CHATBOT_DATABASE),
            TestcontainersConfiguration.username(),
            TestcontainersConfiguration.password());
    chatbotDb = JdbcClient.create(chatbotWritableDataSource);
    coreDb = JdbcClient.create(coreDataSource);
    clearDatabases();
    AdminAccountFixtures.insertAll(adminDataSource);
    session = login(AdminAccountFixtures.KYP);
    CurationFixtures.insertAnime(coreDb, REZERO, "리제로");
    CurationFixtures.insertAnime(coreDb, OTHER_ANIME, "장송의 프리렌");
  }

  @AfterEach
  void clearChatbot() {
    clearDatabases();
  }

  private void clearDatabases() {
    new DatabaseCleaner(new JdbcTemplate(chatbotWritableDataSource)).clear();
    new DatabaseCleaner(new JdbcTemplate(coreDataSource)).clear();
    adminCleaner.clear();
  }

  // ─────────────────────────── HTTP ───────────────────────────

  /** 응답 한 건 — 본문이 JSON 이 아니면 {@code json}이 null 이다. */
  protected record Reply(int status, String raw, JsonNode json) {

    public String type() {
      return json == null ? null : json.path("type").asString();
    }

    /** 목록 묶음의 턴 id(또는 대화 id) 차례. */
    public List<String> ids(String field) {
      List<String> ids = new ArrayList<>();
      json.path("items").forEach(item -> ids.add(item.path(field).asString()));
      return ids;
    }
  }

  /** 로그인한 세션으로 GET. {@code path}의 쿼리 값은 {@link #encode}로 감싼다. */
  protected Reply get(String path) {
    return send(path, true);
  }

  protected Reply getWithoutSession(String path) {
    return send(path, false);
  }

  /** 쿼리 값 인코딩 — 시각의 {@code +09:00}이 그대로 가면 공백이 된다. */
  protected static String encode(String value) {
    return URLEncoder.encode(value, StandardCharsets.UTF_8);
  }

  private Reply send(String path, boolean withSession) {
    HttpRequest.Builder request =
        HttpRequest.newBuilder(URI.create("http://localhost:" + port + path)).GET();
    if (withSession) {
      request.header("Cookie", session);
    }
    try {
      HttpResponse<String> response =
          http.send(request.build(), HttpResponse.BodyHandlers.ofString());
      String raw = response.body();
      JsonNode json =
          raw != null && raw.strip().startsWith("{") ? objectMapper.readTree(raw) : null;
      return new Reply(response.statusCode(), raw, json);
    } catch (InterruptedException exception) {
      Thread.currentThread().interrupt();
      throw new IllegalStateException(exception);
    } catch (IOException exception) {
      throw new UncheckedIOException(exception);
    }
  }

  private String login(AdminAccountFixtures.Account account) throws Exception {
    HttpResponse<String> response =
        http.send(
            HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/auth/login"))
                .header("Content-Type", "application/json")
                .POST(
                    HttpRequest.BodyPublishers.ofString(
                        "{\"id\":\"%s\",\"password\":\"%s\"}"
                            .formatted(account.id(), account.password())))
                .build(),
            HttpResponse.BodyHandlers.ofString());
    assertThat(response.statusCode()).isEqualTo(200);
    return response.headers().allValues("Set-Cookie").stream()
        .filter(cookie -> cookie.startsWith("ADMIN_SESSION="))
        .map(cookie -> cookie.split(";", 2)[0])
        .findFirst()
        .orElseThrow();
  }

  // ─────────────────────────── 챗봇 픽스처 (SQL) ───────────────────────────

  /** 회원 대화 하나. 시작·마지막 턴 시각을 정해 넣는다. */
  protected UUID memberConversation(
      UUID userUid, long animeId, Instant createdAt, Instant lastTurnAt) {
    return conversation(userUid, null, animeId, createdAt, lastTurnAt);
  }

  /** 비로그인 방문자 대화 하나. */
  protected UUID visitorConversation(
      UUID visitorId, long animeId, Instant createdAt, Instant lastTurnAt) {
    return conversation(null, visitorId, animeId, createdAt, lastTurnAt);
  }

  private UUID conversation(
      UUID userUid, UUID visitorId, long animeId, Instant createdAt, Instant lastTurnAt) {
    return chatbotDb
        .sql(
            """
            INSERT INTO conversation (user_uid, visitor_id, anime_id, title, created_at,
                                      last_turn_at)
            VALUES (CAST(:userUid AS uuid), CAST(:visitorId AS uuid), :animeId, '대화 제목', :createdAt,
                    :lastTurnAt)
            RETURNING id
            """)
        .param("userUid", userUid)
        .param("visitorId", visitorId)
        .param("animeId", animeId)
        .param("createdAt", Timestamp.from(createdAt))
        .param("lastTurnAt", Timestamp.from(lastTurnAt))
        .query(UUID.class)
        .single();
  }

  /**
   * 그 대화의 턴 하나 — 소유자·작품은 대화에서 가져온다. 칸은 «이 기능 뒤에 끝난 턴»의 모양이다: 추적 ID·응답 시간이 있고 단가 행은 없다. 토큰은 prompt
   * 100 · completion 10 · embedding 5(합 115).
   *
   * @param result 처리 결과. {@code null}이면 아직 답을 만드는 턴({@code streaming})이다
   * @return 발급된 턴 id
   */
  protected long turn(UUID conversationId, Instant createdAt, String question, String result) {
    return chatbotDb
        .sql(
            """
            INSERT INTO turn (conversation_id, user_uid, visitor_id, anime_id, question, answer,
                              evidence, episode_cut_answer, episode_cut_basis, lang, result,
                              model, embedding_model, prompt_version, prompt_tokens,
                              completion_tokens, embedding_tokens, status, request_id,
                              created_at, trace_id, first_sentence_ms, duration_ms)
            SELECT c.id, c.user_uid, c.visitor_id, c.anime_id, CAST(:question AS text),
                   '답: ' || CAST(:question AS text),
                   CAST('[{"layer":"block","episode":3}]' AS jsonb), 3, 'view', 'ko',
                   CAST(:result AS text),
                   'gpt-test', 'embed-test', 'guide-chat-v7', 100, 10, 5,
                   CASE WHEN CAST(:result AS text) IS NULL THEN 'streaming' ELSE 'done' END,
                   gen_random_uuid(), :createdAt, '4bf92f3577b34da6a3ce929d0e0e4736', 1800,
                   6400
              FROM conversation c WHERE c.id = :conversationId
            RETURNING id
            """)
        .param("conversationId", conversationId)
        .param("question", question)
        .param("result", result)
        .param("createdAt", Timestamp.from(createdAt))
        .query(Long.class)
        .single();
  }

  /** 답변 단가 행 — 단가 단위는 100만 토큰당 마이크로달러. */
  protected long answerPrice(String model, long input, Long cachedInput, long output) {
    return chatbotDb
        .sql(
            """
            INSERT INTO model_price (model, input_usd_micro_per_1m, cached_input_usd_micro_per_1m,
                                     output_usd_micro_per_1m, effective_from)
            VALUES (:model, :input, CAST(:cachedInput AS bigint), :output, '2026-01-01T00:00:00Z')
            RETURNING id
            """)
        .param("model", model)
        .param("input", input)
        .param("cachedInput", cachedInput)
        .param("output", output)
        .query(Long.class)
        .single();
  }

  /** 임베딩 단가 행. */
  protected long embeddingPrice(String model, long embedding) {
    return chatbotDb
        .sql(
            """
            INSERT INTO model_price (model, embedding_usd_micro_per_1m, effective_from)
            VALUES (:model, :embedding, '2026-01-01T00:00:00Z')
            RETURNING id
            """)
        .param("model", model)
        .param("embedding", embedding)
        .query(Long.class)
        .single();
  }

  /** 턴의 토큰 다섯과 단가 행 FK 둘을 정해 넣는다. */
  protected void priceTurn(
      long turnId,
      int prompt,
      int cached,
      int completion,
      int reasoning,
      int embedding,
      Long answerPriceId,
      Long embeddingPriceId) {
    chatbotDb
        .sql(
            """
            UPDATE turn SET prompt_tokens = :prompt, cached_tokens = :cached,
                            completion_tokens = :completion, reasoning_tokens = :reasoning,
                            embedding_tokens = :embedding,
                            model_price_id = CAST(:answerPriceId AS bigint),
                            embedding_model_price_id = CAST(:embeddingPriceId AS bigint)
             WHERE id = :turnId
            """)
        .param("prompt", prompt)
        .param("cached", cached)
        .param("completion", completion)
        .param("reasoning", reasoning)
        .param("embedding", embedding)
        .param("answerPriceId", answerPriceId)
        .param("embeddingPriceId", embeddingPriceId)
        .param("turnId", turnId)
        .update();
  }
}
