package com.yris.admin.reveal;

import static org.assertj.core.api.Assertions.assertThat;

import com.yris.admin.crossdb.GuideGenStatementCounting;
import com.yris.admin.review.ReviewFixtures;
import com.yris.admin.testsupport.AdminSessionTestSupport;
import com.yris.admin.testsupport.PostgresSpringBootTest;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import javax.sql.DataSource;
import net.ttddyy.dsproxy.QueryCountHolder;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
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
 * 케이스 9 — 공개 회차 목록 한 쪽의 문장 수가 쪽에 든 묶음 수와 무관하게 둘(쪽·종류 칸별 수)인가.
 *
 * <p>묶음마다 묻는 조회가 하나라도 끼면 쪽에 든 묶음 수에 비례해 문장이 는다. 파이프라인 저장소 데이터소스를 타입을 유지한 채 감싸 문장을 센다 — 사실 목록 문장 수
 * 시험과 같은 장치({@link GuideGenStatementCounting})이고 그 문맥을 함께 쓴다.
 */
@PostgresSpringBootTest
@AutoConfigureMockMvc
@Import(GuideGenStatementCounting.class)
class NameRevealStatementCountIT {

  private static final long ANIME_ID = 52L;
  private static final String COUNTER = GuideGenStatementCounting.COUNTER;

  @Autowired private MockMvcTester mvc;

  @Autowired private ObjectMapper objectMapper;

  @Autowired
  @Qualifier("guideGenDataSource")
  private DataSource guideGenDataSource;

  @AfterEach
  void clearFixtures() {
    NameRevealFixtures.clear(guideGen());
    ReviewFixtures.clear(guideGen());
  }

  @ParameterizedTest(name = "묶음 {0}개")
  @ValueSource(ints = {3, 20})
  @DisplayName("한 쪽은 쪽에 든 묶음 수와 무관하게 문장 둘이다")
  void pageTakesTwoStatements(int groups) {
    for (int index = 0; index < groups; index++) {
      String key = "52:character:c%02d".formatted(index);
      NameRevealFixtures.policy(ANIME_ID, key)
          .surfaces("Crew %02d".formatted(index))
          .source("registry")
          .basis("registry")
          .group(key, "registry")
          .insert(guideGen());
      NameRevealFixtures.policy(ANIME_ID, "roster:c%02d".formatted(index))
          .surfaces("선원 %02d".formatted(index))
          .source("roster")
          .basis("link")
          .group(key, "roster")
          .insert(guideGen());
    }
    ReviewFixtures.view(ANIME_ID, 1, "en", "episode-summary")
        .masking(2, List.of("Crew 00", "Crew 01"))
        .insert(guideGen());

    QueryCountHolder.clear();
    MvcTestResult result =
        mvc.get()
            .uri("/v1/anime/{animeId}/name-reveals?q={q}", ANIME_ID, "Crew")
            .session(
                AdminSessionTestSupport.authenticatedSession(
                    AdminSessionTestSupport.ACCOUNT_ID, Instant.now()))
            .exchange();
    long statements = QueryCountHolder.get(COUNTER).getTotal();

    assertThat(result).hasStatusOk();
    JsonNode body =
        objectMapper.readTree(
            new String(result.getResponse().getContentAsByteArray(), StandardCharsets.UTF_8));
    assertThat(body.get("page").get("items").size()).isEqualTo(groups);
    assertThat(statements).as("문장 수").isEqualTo(2);
  }

  private JdbcClient guideGen() {
    return JdbcClient.create(guideGenDataSource);
  }
}
