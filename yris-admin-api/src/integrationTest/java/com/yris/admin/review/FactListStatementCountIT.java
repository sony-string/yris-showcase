package com.yris.admin.review;

import static org.assertj.core.api.Assertions.assertThat;

import com.yris.admin.crossdb.GuideGenStatementCounting;
import com.yris.admin.crossdb.guidegen.repository.ContractViewSql;
import com.yris.admin.review.FactFixtures.Fact;
import com.yris.admin.testsupport.AdminSessionTestSupport;
import com.yris.admin.testsupport.PostgresSpringBootTest;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import javax.sql.DataSource;
import net.ttddyy.dsproxy.QueryCountHolder;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * 케이스 8 — 사실 목록 한 쪽의 문장 수가 쪽 크기와 무관하게 고정인가(빈 쪽은 둘).
 *
 * <p>사실마다 묻는 조회가 하나라도 끼면 쪽 크기에 비례해 문장이 는다. 파이프라인 저장소 데이터소스를 타입을 유지한 채 감싸(커넥션만 계수 프록시로 내준다) JPA·JDBC
 * 문장을 함께 센다. 감싼 문맥은 문장 수 시험끼리 함께 쓴다({@link GuideGenStatementCounting}).
 */
@PostgresSpringBootTest
@AutoConfigureMockMvc
@Import(GuideGenStatementCounting.class)
class FactListStatementCountIT {

  private static final long ANIME_ID = 33L;
  private static final String COUNTER = GuideGenStatementCounting.COUNTER;

  @Autowired private MockMvcTester mvc;

  @Autowired private ObjectMapper objectMapper;

  @Autowired
  @Qualifier("guideGenDataSource")
  private DataSource guideGenDataSource;

  @AfterEach
  void clearFixtures() {
    FactFixtures.clear(guideGen());
  }

  @ParameterizedTest(name = "쪽 크기 {0}")
  @ValueSource(ints = {10, 50})
  @DisplayName("한 쪽은 쪽 크기와 무관하게 문장 아홉이고, 대기 수는 발주 검사의 조건 조각과 같다")
  void pageTakesNineStatements(int size) {
    for (int episode = 1; episode <= 6; episode++) {
      List<Fact> facts = new ArrayList<>();
      for (int index = 0; index < 10; index++) {
        String key = "33:character:c%d-%d".formatted(episode, index);
        facts.add(
            Fact.of(
                key,
                """
                {"characters": [{"entityId": "%s", "description": "d",
                  "relations": [{"characterEntityId": "33:character:c1-0", "typeTag": ["friend"],
                                 "lineTag": "Affinity", "description": "r"}]}]}
                """
                    .formatted(key)));
      }
      FactFixtures.insertActiveFacts(guideGen(), ANIME_ID, episode, "character-graph", facts);
    }
    FactFixtures.enqueue(
        guideGen(),
        FactFixtures.targetKey(ANIME_ID, 2, "character-graph"),
        "{\"fold_key\": \"33:character:c2-0\", \"episode_ordinal\": 2, \"remove\": true}",
        "admin-example");
    FactFixtures.enqueue(
        guideGen(),
        FactFixtures.targetKey(ANIME_ID, 6, "character-graph"),
        "{\"fold_key\": \"33:character:c3-1\", \"remove\": true}",
        "admin-example");

    QueryCountHolder.clear();
    MvcTestResult result =
        mvc.get()
            .uri("/v1/anime/{animeId}/facts?size={size}", ANIME_ID, size)
            .session(
                AdminSessionTestSupport.authenticatedSession(
                    AdminSessionTestSupport.ACCOUNT_ID, Instant.now()))
            .exchange();
    long statements = QueryCountHolder.get(COUNTER).getTotal();

    assertThat(result).hasStatusOk();
    JsonNode body =
        objectMapper.readTree(
            new String(result.getResponse().getContentAsByteArray(), StandardCharsets.UTF_8));
    assertThat(body.get("subjects").size()).isEqualTo(size);
    assertThat(statements).as("문장 수").isEqualTo(9);
    long contractCount =
        guideGen()
            .sql(ContractViewSql.OPEN_SOURCE_FACT_COMMAND_COUNT)
            .param("animeId", ANIME_ID)
            .query(Long.class)
            .single();
    assertThat(body.get("summary").get("pendingSourceCommandCount").longValue())
        .isEqualTo(contractCount)
        .isEqualTo(2);
  }

  /** 빈 쪽은 대상 쪽과 읽기 전용 수 두 문장으로 끝난다 — 고른 대상이 없으면 재료를 읽지 않는다. */
  @Test
  @DisplayName("빈 쪽은 문장 둘이다")
  void emptyPageTakesTwoStatements() {
    FactFixtures.insertActiveFact(
        guideGen(),
        ANIME_ID,
        1,
        "timeline",
        "33:timeline:only",
        "{\"timeline\": [{\"title\": \"Only\", \"description\": \"d\"}]}");

    QueryCountHolder.clear();
    MvcTestResult result =
        mvc.get()
            .uri("/v1/anime/{animeId}/facts?episode=2", ANIME_ID)
            .session(
                AdminSessionTestSupport.authenticatedSession(
                    AdminSessionTestSupport.ACCOUNT_ID, Instant.now()))
            .exchange();
    long statements = QueryCountHolder.get(COUNTER).getTotal();

    assertThat(result).hasStatusOk();
    JsonNode body =
        objectMapper.readTree(
            new String(result.getResponse().getContentAsByteArray(), StandardCharsets.UTF_8));
    assertThat(body.get("subjects").size()).isZero();
    assertThat(statements).as("문장 수").isEqualTo(2);
  }

  private JdbcClient guideGen() {
    return JdbcClient.create(guideGenDataSource);
  }
}
