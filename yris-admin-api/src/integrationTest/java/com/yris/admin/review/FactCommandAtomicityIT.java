package com.yris.admin.review;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doCallRealMethod;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import com.yris.admin.crossdb.guidegen.repository.FactCommandWriter;
import com.yris.admin.testsupport.AdminSessionTestSupport;
import com.yris.admin.testsupport.PostgresSpringBootTest;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.ObjectMapper;

/**
 * 사실 목록 쓰기의 «전부 아니면 전무» — 계약 호출 도중의 실패가 앞선 취소·적재까지 되돌리는가.
 *
 * <p>쓰기 빈을 감시해 둘째 적재를 실패시키고, 취소 직전에 그 명령을 소화된 상태로 바꿔 경합을 만든다. 감시 빈은 문맥을 따로 띄우므로 이 두 경우만 이 클래스에 둔다.
 */
@PostgresSpringBootTest
@AutoConfigureMockMvc
class FactCommandAtomicityIT {

  private static final long ANIME_ID = 35L;
  private static final String GRAPH = "character-graph";
  private static final String EREN = "35:character:eren";

  @Autowired private MockMvcTester mvc;

  @Autowired private ObjectMapper objectMapper;

  @MockitoSpyBean private FactCommandWriter factCommandWriter;

  @Autowired
  @Qualifier("guideGenDataSource")
  private DataSource guideGenDataSource;

  @AfterEach
  void clearFixtures() {
    FactFixtures.clear(guideGen());
  }

  /** 케이스 15 뒤쪽. */
  @Test
  @DisplayName("둘째 적재가 예외면 첫 적재와 대기 명령 취소까지 되돌아가 명령 표가 요청 전과 같다")
  void secondEnqueueFailureRollsBackEverything() {
    graphFact();
    UUID pending = pendingOnFirstRelation();
    doCallRealMethod()
        .doThrow(new IllegalStateException("second enqueue fails"))
        .when(factCommandWriter)
        .enqueue(any(), any(), any(), any());

    MvcTestResult result =
        post(
            "/v1/anime/{animeId}/facts/corrections",
            """
            {"fact": %s, "items": [
              {"path": "characters.0.relations.0", "digest": "%s", "fields": {"lineTag": "Hostility"}},
              {"path": "characters.0.relations.1", "digest": "%s", "fields": {"lineTag": "Mixed"}}],
             "reason": "r"}
            """
                .formatted(
                    factJson(),
                    digest("characters.0.relations.0"),
                    digest("characters.0.relations.1")));

    assertThat(result.getResponse().getStatus()).isGreaterThanOrEqualTo(500);
    verify(factCommandWriter).cancel(eq(pending), any(), any());
    verify(factCommandWriter, times(2)).enqueue(any(), any(), any(), any());
    assertThat(openCommandIds()).containsExactly(pending);
    assertThat(commandCount()).isEqualTo(1);
  }

  /** 케이스 27. */
  @Test
  @DisplayName("취소할 대기 명령이 그사이 소화되면 404 fact-not-found이고 새 명령은 남지 않는다")
  void pendingConsumedWhileReplacing() {
    graphFact();
    UUID pending = pendingOnFirstRelation();
    doAnswer(
            invocation -> {
              guideGen()
                  .sql(
                      "UPDATE review_command SET fulfilled = true, fulfilled_at = now()"
                          + " WHERE command_id = :commandId")
                  .param("commandId", pending)
                  .update();
              return invocation.callRealMethod();
            })
        .when(factCommandWriter)
        .cancel(any(), any(), any());

    MvcTestResult result =
        post(
            "/v1/anime/{animeId}/facts/corrections",
            """
            {"fact": %s, "items": [
              {"path": "characters.0.relations.0", "digest": "%s", "fields": {"lineTag": "Hostility"}}]}
            """
                .formatted(factJson(), digest("characters.0.relations.0")));

    assertThat(result).hasStatus(404);
    verify(factCommandWriter).cancel(eq(pending), any(), any());
    verify(factCommandWriter, never()).enqueue(any(), any(), any(), any());
    assertThat(
            objectMapper
                .readTree(
                    new String(
                        result.getResponse().getContentAsByteArray(), StandardCharsets.UTF_8))
                .get("type")
                .stringValue())
        .endsWith("fact-not-found");
    assertThat(commandCount()).isEqualTo(1);
  }

  private void graphFact() {
    FactFixtures.insertActiveFact(
        guideGen(),
        ANIME_ID,
        7,
        GRAPH,
        EREN,
        """
        {"characters": [{"entityId": "35:character:eren", "description": "Lead",
          "relations": [
            {"characterEntityId": "35:character:mikasa", "typeTag": ["friend"],
             "lineTag": "Affinity", "description": "Friend"},
            {"characterEntityId": "35:character:armin", "typeTag": ["friend"],
             "lineTag": "Neutral", "description": "Friend"}]}]}
        """);
  }

  private UUID pendingOnFirstRelation() {
    return FactFixtures.enqueue(
        guideGen(),
        FactFixtures.targetKey(ANIME_ID, 7, GRAPH),
        ("{\"fold_key\": \"%s\", \"episode_ordinal\": 7, \"fact_path\":"
                + " \"characters.0.relations.0\", \"item_digest\": \"%s\","
                + " \"corrected_fields\": {\"lineTag\": \"Mixed\"}}")
            .formatted(EREN, digest("characters.0.relations.0")),
        "admin-other");
  }

  private static String factJson() {
    return "{\"episode\": 7, \"block\": \"%s\", \"foldKey\": \"%s\", \"ordinal\": 1}"
        .formatted(GRAPH, EREN);
  }

  private String digest(String path) {
    return FactFixtures.itemDigest(guideGen(), ANIME_ID, 7, GRAPH, EREN, path);
  }

  private MvcTestResult post(String uri, String body) {
    return mvc.post()
        .uri(uri, ANIME_ID)
        .session(
            AdminSessionTestSupport.authenticatedSession(
                AdminSessionTestSupport.ACCOUNT_ID, Instant.now()))
        .contentType(MediaType.APPLICATION_JSON)
        .content(body)
        .exchange();
  }

  private List<UUID> openCommandIds() {
    return guideGen()
        .sql(
            "SELECT command_id FROM review_command"
                + " WHERE anime_id = :animeId AND canceled_at IS NULL AND NOT fulfilled")
        .param("animeId", ANIME_ID)
        .query(UUID.class)
        .list();
  }

  private long commandCount() {
    return guideGen()
        .sql("SELECT count(*) FROM review_command WHERE anime_id = :animeId")
        .param("animeId", ANIME_ID)
        .query(Long.class)
        .single();
  }

  private JdbcClient guideGen() {
    return JdbcClient.create(guideGenDataSource);
  }
}
