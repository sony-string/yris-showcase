package com.yris.admin.activity;

import static org.assertj.core.api.Assertions.assertThat;

import com.yris.admin.job.GuideGenJobFixtures;
import com.yris.admin.testsupport.AdminSessionTestSupport;
import com.yris.admin.testsupport.PostgresSpringBootTest;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

/**
 * 상태 전이 조회를 <strong>실제 계약 뷰 위에서</strong> 돌린다(SPEC-FDH-144-transitions §4 케이스 1~9).
 *
 * <p>원본 픽스처는 전이 이력 표({@code view_status_transition})에 넣고 응답은 HTTP로 읽는다 — 뷰 컬럼이 컨트롤러까지 이름 그대로 흐르는지가
 * 이 시험의 값이다. 연결 실패(503)는 실 DB로 재현할 수 없어 단위 시험이 진다.
 */
@PostgresSpringBootTest
@AutoConfigureMockMvc
class ActivityTransitionsIT {

  private static final long ANIME_ID = 21L;
  private static final long UNREGISTERED_ANIME_ID = 22L;
  private static final String TRANSITIONS = "/v1/anime/%d/activities/transitions";

  private static final String ACTOR_YOUNGPYO = "김영표";
  private static final String PIPELINE = TransitionFixtures.PIPELINE;

  private static final OffsetDateTime BASE_TIME =
      OffsetDateTime.of(2026, 8, 1, 0, 0, 0, 0, ZoneOffset.UTC);

  @Autowired private MockMvcTester mvc;

  @Autowired
  @Qualifier("guideGenDataSource")
  private DataSource guideGenDataSource;

  @BeforeEach
  void registerAnime() {
    GuideGenJobFixtures.registerAnime(guideGen(), ANIME_ID);
  }

  @AfterEach
  void clearFixtures() {
    TransitionFixtures.clear(guideGen());
    GuideGenJobFixtures.clear(guideGen());
  }

  @Nested
  @DisplayName("정렬과 통과")
  class OrderingAndPassThrough {

    /** 케이스 1 — 한 트랜잭션의 전이 3건은 시각이 같다. 선후는 전이 번호가 정한다. */
    @Test
    @DisplayName("시각이 같은 전이 3건도 전이 번호 내림차순으로 고정된다")
    void ordersByTransitionIdDescending() {
      long earlier = view(null, "draft", PIPELINE, "materialize", at(0));
      long first = view("draft", "validated", PIPELINE, "validate", at(1));
      long second = view("validated", "approved", ACTOR_YOUNGPYO, "approve", at(1));
      long third = view("approved", "published", PIPELINE, "publish", at(1));

      assertThat(get(TRANSITIONS.formatted(ANIME_ID)))
          .hasStatusOk()
          .bodyJson()
          .extractingPath("$.page.items[*].transitionId")
          .asArray()
          .containsExactly((int) third, (int) second, (int) first, (int) earlier);
    }

    /** 케이스 2 — 12컬럼 원값. 첫 상태와 사유의 null이 그대로 온다. */
    @Test
    @DisplayName("재물질화 전이의 뷰 컬럼 12종이 원값 그대로 실린다")
    void passesEveryViewColumnThrough() {
      long id =
          TransitionFixtures.insert(
              guideGen(),
              ANIME_ID,
              3,
              "ko",
              "deduction-board",
              4,
              null,
              "draft",
              PIPELINE,
              "rematerialize",
              null,
              at(2));

      assertThat(get(TRANSITIONS.formatted(ANIME_ID)))
          .hasStatusOk()
          .bodyJson()
          .isLenientlyEqualTo(
              """
              {"page": {"items": [{"transitionId": %d, "animeId": 21, "boundaryN": 3,
                                   "lang": "ko", "blockType": "deduction-board", "version": 4,
                                   "fromStatus": null, "toStatus": "draft", "actor": "pipeline",
                                   "cause": "rematerialize", "reason": null,
                                   "occurredAt": "2026-08-01T02:00:00Z"}],
                        "page": 1, "size": 20, "totalCount": 1},
               "summary": {"totalCount": 1}}
              """
                  .formatted(id));
    }
  }

  @Nested
  @DisplayName("필터")
  class Filters {

    /** 케이스 3 — 원인을 신고하지 않은 전이도 행위자 열에 따라 어느 한쪽에 든다. */
    @Test
    @DisplayName("사람 갈래는 행위자가 pipeline이 아닌 행, 파이프라인 갈래는 pipeline인 행이다")
    void splitsHumanAndPipelineByActor() {
      long approve = view("validated", "approved", ACTOR_YOUNGPYO, "approve", at(0));
      long humanUnattributed = view("approved", "hidden", ACTOR_YOUNGPYO, "unattributed", at(1));
      long validate = view("draft", "validated", PIPELINE, "validate", at(2));
      long pipelineUnattributed = view("hidden", "approved", PIPELINE, "unattributed", at(3));

      assertThat(get(TRANSITIONS.formatted(ANIME_ID) + "?group=human"))
          .hasStatusOk()
          .bodyJson()
          .extractingPath("$.page.items[*].transitionId")
          .asArray()
          .containsExactly((int) humanUnattributed, (int) approve);
      assertThat(get(TRANSITIONS.formatted(ANIME_ID) + "?group=pipeline"))
          .hasStatusOk()
          .bodyJson()
          .extractingPath("$.page.items[*].transitionId")
          .asArray()
          .containsExactly((int) pipelineUnattributed, (int) validate);
    }

    /** 케이스 4 — 게시·롤백은 원인 코드로 가른다. 게시 행은 파이프라인 갈래에도 든다. */
    @Test
    @DisplayName("게시 갈래는 publish 2건, 롤백 갈래는 rollback 1건이다")
    void filtersPublishAndRollbackByCause() {
      view("approved", "published", PIPELINE, "publish", at(0));
      view("approved", "published", PIPELINE, "publish", at(1));
      view("published", "published", ACTOR_YOUNGPYO, "rollback", at(2));
      view("draft", "validated", PIPELINE, "validate", at(3));

      assertThat(get(TRANSITIONS.formatted(ANIME_ID) + "?group=publish"))
          .hasStatusOk()
          .bodyJson()
          .extractingPath("$.page.items[*].cause")
          .asArray()
          .containsExactly("publish", "publish");
      assertThat(get(TRANSITIONS.formatted(ANIME_ID) + "?group=rollback"))
          .hasStatusOk()
          .bodyJson()
          .extractingPath("$.page.items[*].cause")
          .asArray()
          .containsExactly("rollback");
    }

    /** 케이스 5 — 명령 갈래 슬러그도 여기서는 모르는 값이다. */
    @Test
    @DisplayName("모르는 갈래는 400 invalid-request다")
    void rejectsUnknownGroup() {
      assertThat(get(TRANSITIONS.formatted(ANIME_ID) + "?group=foo"))
          .hasStatus(400)
          .bodyJson()
          .isLenientlyEqualTo("{\"type\": \"invalid-request\"}");
      assertThat(get(TRANSITIONS.formatted(ANIME_ID) + "?group=glossary"))
          .hasStatus(400)
          .bodyJson()
          .isLenientlyEqualTo("{\"type\": \"invalid-request\"}");
    }

    /** 케이스 6 — 이름 검색은 사람만 대상이다. 파이프라인 전이는 칩이 담당한다. */
    @Test
    @DisplayName("actor=pipe는 0건이고 actor=영표는 김영표 행만이다")
    void searchesHumanNamesOnly() {
      view("validated", "approved", ACTOR_YOUNGPYO, "approve", at(0));
      view("draft", "validated", PIPELINE, "validate", at(1));

      assertThat(get(TRANSITIONS.formatted(ANIME_ID) + "?actor=pipe"))
          .hasStatusOk()
          .bodyJson()
          .extractingPath("$.page.items")
          .asArray()
          .isEmpty();
      assertThat(get(TRANSITIONS.formatted(ANIME_ID) + "?actor=영표"))
          .hasStatusOk()
          .bodyJson()
          .extractingPath("$.page.items[*].actor")
          .asArray()
          .containsExactly(ACTOR_YOUNGPYO);
    }

    /** 케이스 7 — 축이 둘이면 둘 다 만족하는 행만. 시작 포함·끝 미포함은 명령 기록과 같다. */
    @Test
    @DisplayName("기간과 게시 갈래를 함께 걸면 둘 다 만족하는 행만 남는다")
    void combinesPeriodAndGroup() {
      view("approved", "published", PIPELINE, "publish", at(0));
      long inside = view("approved", "published", PIPELINE, "publish", at(2));
      view("draft", "validated", PIPELINE, "validate", at(2));
      view("approved", "published", PIPELINE, "publish", at(4));

      assertThat(
              get(
                  TRANSITIONS.formatted(ANIME_ID)
                      + "?group=publish&from=2026-08-01T02:00:00Z&to=2026-08-01T04:00:00Z"))
          .hasStatusOk()
          .bodyJson()
          .extractingPath("$.page.items[*].transitionId")
          .asArray()
          .containsExactly((int) inside);
    }
  }

  @Nested
  @DisplayName("페이지·거절·빈 상태")
  class PagingAndRejections {

    /** 케이스 8 — 312건의 2페이지. 요약은 필터를 보지 않는다. */
    @Test
    @DisplayName("312건은 2페이지에 20건이고 요약은 필터와 무관하게 312다")
    void pagesAndSummarizes() {
      TransitionFixtures.insertMaterializations(guideGen(), ANIME_ID, 312, BASE_TIME);

      assertThat(get(TRANSITIONS.formatted(ANIME_ID) + "?page=2"))
          .hasStatusOk()
          .bodyJson()
          .isLenientlyEqualTo(
              "{\"page\": {\"page\": 2, \"size\": 20, \"totalCount\": 312},"
                  + " \"summary\": {\"totalCount\": 312}}")
          .extractingPath("$.page.items")
          .asArray()
          .hasSize(20);
      assertThat(get(TRANSITIONS.formatted(ANIME_ID) + "?group=human"))
          .hasStatusOk()
          .bodyJson()
          .isLenientlyEqualTo(
              "{\"page\": {\"items\": [], \"totalCount\": 0}, \"summary\": {\"totalCount\": 312}}");
    }

    /** 케이스 9 — 미등록 작품. */
    @Test
    @DisplayName("미등록 작품은 404 not-found다")
    void rejectsUnregisteredAnime() {
      assertThat(get(TRANSITIONS.formatted(UNREGISTERED_ANIME_ID)))
          .hasStatus(404)
          .bodyJson()
          .isLenientlyEqualTo("{\"type\": \"not-found\"}");
    }

    /** 케이스 9 세션 갈래. */
    @Test
    @DisplayName("세션이 없으면 401이다")
    void rejectsWithoutSession() {
      assertThat(mvc.get().uri(TRANSITIONS.formatted(ANIME_ID)).exchange()).hasStatus(401);
    }

    /** 케이스 16의 서버 쪽 — 등록됐고 전이가 없으면 정상 응답이다. */
    @Test
    @DisplayName("전이 없는 작품은 200·빈 목록·요약 0이다")
    void answersEmptyForTransitionlessAnime() {
      assertThat(get(TRANSITIONS.formatted(ANIME_ID)))
          .hasStatusOk()
          .bodyJson()
          .isLenientlyEqualTo(
              "{\"page\": {\"items\": [], \"page\": 1, \"size\": 20, \"totalCount\": 0},"
                  + " \"summary\": {\"totalCount\": 0}}");
    }
  }

  /** 3화 · ko · 증거/추론 보드 · 판 3 위의 전이 한 줄 — 케이스들이 좌표를 바꿀 이유가 없다. */
  private long view(
      String fromStatus, String toStatus, String actor, String cause, OffsetDateTime at) {
    return TransitionFixtures.insert(
        guideGen(),
        ANIME_ID,
        3,
        "ko",
        "deduction-board",
        3,
        fromStatus,
        toStatus,
        actor,
        cause,
        null,
        at);
  }

  private static OffsetDateTime at(int hourOffset) {
    return BASE_TIME.plusHours(hourOffset);
  }

  private MvcTestResult get(String uri) {
    return mvc.get()
        .uri(uri)
        .session(
            AdminSessionTestSupport.authenticatedSession(
                AdminSessionTestSupport.ACCOUNT_ID, Instant.now()))
        .exchange();
  }

  private JdbcClient guideGen() {
    return JdbcClient.create(guideGenDataSource);
  }
}
