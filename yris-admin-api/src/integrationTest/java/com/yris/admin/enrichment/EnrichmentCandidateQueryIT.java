package com.yris.admin.enrichment;

import static org.assertj.core.api.Assertions.assertThat;

import com.jayway.jsonpath.JsonPath;
import com.yris.admin.enrichment.EnrichmentFixtures.CandidateSeed;
import com.yris.admin.enrichment.service.FailedCondition;
import com.yris.admin.testsupport.AdminSessionTestSupport;
import com.yris.admin.testsupport.PostgresSpringBootTest;
import java.io.UncheckedIOException;
import java.io.UnsupportedEncodingException;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

/**
 * 대기 후보 목록을 <strong>실제 계약 뷰 위에서</strong> 돌린다(SPEC §4 케이스 1~12·14~21).
 *
 * <p>서비스가 아니라 HTTP로 두드리는 것은 이 슬라이스가 지는 약속에 <strong>응답의 모양</strong>이 포함되기 때문이다 — 칸 이름과 {@code jsonb}
 * 칸이 객체라는 사실이 곧 화면과의 계약이고, 서비스 반환값만 보면 그 계약이 검사되지 않는다.
 *
 * <p>정렬·좁히기·쪽 나누기·건수가 전부 SQL이라 그 판정은 여기서만 검사된다.
 */
@PostgresSpringBootTest
@AutoConfigureMockMvc
class EnrichmentCandidateQueryIT {

  private static final long ANIME_ID = 21L;
  private static final long OTHER_ANIME_ID = 22L;
  private static final String CANDIDATES = "/v1/anime/%d/enrichment-candidates";

  @Autowired private MockMvcTester mvc;

  @Autowired
  @Qualifier("guideGenDataSource")
  private DataSource guideGenDataSource;

  @AfterEach
  void clearFixtures() {
    EnrichmentFixtures.clear(guideGen());
  }

  @Nested
  @DisplayName("정렬과 쪽")
  class OrderingAndPaging {

    /** 케이스 1 — 회차 오름차순, 동률은 후보 식별자 오름차순. */
    @Test
    @DisplayName("1화 두 건이 5화보다 앞서고 동률은 후보 식별자로 끊긴다")
    void ordersByEpisodeThenCandidateId() {
      UUID second = id("b");
      UUID first = id("a");
      insert(CandidateSeed.waiting(second, ANIME_ID, 1));
      insert(CandidateSeed.waiting(first, ANIME_ID, 1));
      UUID later = id("c");
      insert(CandidateSeed.waiting(later, ANIME_ID, 5));

      assertThat(idsOf(get(uri(ANIME_ID, ""))))
          .containsExactly(first.toString(), second.toString(), later.toString());
    }

    /** 케이스 2 — 같은 회차 3건이 쪽 경계에 걸려도 합집합에 중복·누락이 없다. */
    @Test
    @DisplayName("쪽 경계의 동률 3건이 두 쪽에 걸쳐 정확히 한 번씩 실린다")
    void keepsTieRowsStableAcrossPages() {
      List<UUID> tied = List.of(id("a"), id("b"), id("c"));
      tied.forEach(candidateId -> insert(CandidateSeed.waiting(candidateId, ANIME_ID, 1)));

      List<String> combined =
          Stream.concat(
                  idsOf(get(uri(ANIME_ID, "?page=1&size=2"))).stream(),
                  idsOf(get(uri(ANIME_ID, "?page=2&size=2"))).stream())
              .toList();

      assertThat(combined)
          .containsExactlyElementsOf(tied.stream().map(UUID::toString).sorted().toList());
    }

    /** 케이스 19 — 상한 초과는 거부가 아니라 접기이고, 응답의 쪽 크기가 접힌 실효값이다. */
    @Test
    @DisplayName("쪽 크기 999는 50으로 접히고 그 값이 응답에 실린다")
    void foldsOversizedPageSize() {
      insert(CandidateSeed.waiting(id("a"), ANIME_ID, 1));

      MvcTestResult result = get(uri(ANIME_ID, "?size=999"));

      assertThat(result).hasStatusOk();
      assertThat(intAt(result, "$.size")).isEqualTo(50);
    }

    /** 케이스 21 — 범위 밖 쪽은 형식 위반이 아니다. */
    @Test
    @DisplayName("전체 3건에 9쪽을 물으면 200 · 빈 목록 · 전체 건수 3")
    void answersOutOfRangePageWithEmptyList() {
      for (int episode = 1; episode <= 3; episode++) {
        insert(CandidateSeed.waiting(UUID.randomUUID(), ANIME_ID, episode));
      }

      MvcTestResult result = get(uri(ANIME_ID, "?page=9"));

      assertThat(result).hasStatusOk();
      assertThat(idsOf(result)).isEmpty();
      assertThat(intAt(result, "$.totalCount")).isEqualTo(3);
    }

    /** 쪽 크기를 싣지 않으면 기본값 20이 실효값으로 내려간다. */
    @Test
    @DisplayName("쪽 크기를 생략하면 기본값 20으로 선다")
    void defaultsPageSizeToTwenty() {
      insert(CandidateSeed.waiting(id("a"), ANIME_ID, 1));

      MvcTestResult result = get(uri(ANIME_ID, ""));

      assertThat(intAt(result, "$.page")).isEqualTo(1);
      assertThat(intAt(result, "$.size")).isEqualTo(20);
    }
  }

  @Nested
  @DisplayName("카드 행")
  class CardRow {

    /** 케이스 3 — 뷰 컬럼 16종 + 지목 키 + 판정 축 = 18칸. */
    @Test
    @DisplayName("모든 칸이 찬 행이 18칸으로 도착한다")
    void carriesEighteenFields() {
      UUID candidateId = id("a");
      insert(CandidateSeed.waiting(candidateId, ANIME_ID, 1));
      EnrichmentFixtures.insertEpisodeTitle(guideGen(), ANIME_ID, 1, "나는 루피!");

      MvcTestResult result = get(uri(ANIME_ID, ""));
      Map<String, Object> row = JsonPath.read(body(result), "$.items[0]");

      assertThat(row)
          .containsOnlyKeys(
              "candidateId",
              "episodeN",
              "targetLabel",
              "blockType",
              "confidenceScore",
              "thresholdT",
              "candidateContent",
              "candidatePayload",
              "citationLines",
              "entityRefs",
              "conditionLineCite",
              "conditionConfidence",
              "conditionNoForwardBleed",
              "conditionHarness",
              "conditionNoNewEntity",
              "harnessStopReason",
              "harnessFindings",
              "decision");
      assertThat(row)
          .containsEntry("candidateId", candidateId.toString())
          .containsEntry("episodeN", 1)
          .containsEntry("targetLabel", "나는 루피!")
          .containsEntry("blockType", "ability-table")
          .containsEntry("candidateContent", "루피는 고무고무 열매를 먹은 고무 인간이다.")
          .containsEntry("citationLines", List.of(363, 364, 410))
          .containsEntry("conditionLineCite", true)
          .containsEntry("conditionHarness", false)
          .containsEntry("harnessStopReason", "round0_unsafe")
          .containsEntry("decision", "none");
      assertThat(((Number) row.get("confidenceScore")).doubleValue()).isEqualTo(0.910d);
      assertThat(((Number) row.get("thresholdT")).doubleValue()).isEqualTo(0.850d);
    }

    /** 케이스 4 — JSON 세 칸이 값 그대로 실리고, 계약이 더한 미지 키도 살아남는다. */
    @Test
    @DisplayName("JSON 칸이 이중 인코딩 없이 객체로 실리고 미지 키가 보존된다")
    void keepsJsonColumnsAsValues() {
      UUID candidateId = id("a");
      insert(
          CandidateSeed.waiting(candidateId, ANIME_ID, 1)
              .withPayload(
                  """
                  {"content": "본문", "block_type": "ability-table",\
                  "entity_refs": ["21:character:luffy"], "future_key": {"nested": 7}}"""));

      String body = body(get(uri(ANIME_ID, "")));

      assertThat((Object) JsonPath.read(body, "$.items[0].candidatePayload"))
          .as("문자열이면 화면이 이중 파싱해야 한다")
          .isInstanceOf(Map.class);
      assertThat((Object) JsonPath.read(body, "$.items[0].candidatePayload.future_key.nested"))
          .isEqualTo(7);
      assertThat((Object) JsonPath.read(body, "$.items[0].entityRefs"))
          .isEqualTo(List.of("21:character:luffy"));
      assertThat((Object) JsonPath.read(body, "$.items[0].harnessFindings[0].criterion"))
          .isEqualTo("specificity");
      assertThat((Object) JsonPath.read(body, "$.items[0].harnessFindings[0].evidence_line"))
          .as("안쪽 키는 계약 표기 그대로다")
          .isEqualTo(1);
    }

    /** 케이스 5 — 빈 값 여덟 갈래가 서로 다른 원값으로 도착한다. */
    @Test
    @DisplayName("null·빈 문자열·빈 배열이 하나로 뭉치지 않는다")
    void keepsEmptyValuesApart() {
      insert(CandidateSeed.waiting(id("a"), ANIME_ID, 1).empty());

      String body = body(get(uri(ANIME_ID, "")));

      assertThat((Object) JsonPath.read(body, "$.items[0].confidenceScore")).isNull();
      assertThat((Object) JsonPath.read(body, "$.items[0].thresholdT")).isNull();
      assertThat((Object) JsonPath.read(body, "$.items[0].targetLabel")).isNull();
      assertThat((Object) JsonPath.read(body, "$.items[0].harnessStopReason")).isNull();
      assertThat((Object) JsonPath.read(body, "$.items[0].candidateContent")).isEqualTo("");
      assertThat((Object) JsonPath.read(body, "$.items[0].citationLines")).isEqualTo(List.of());
      assertThat((Object) JsonPath.read(body, "$.items[0].entityRefs")).isEqualTo(List.of());
      assertThat((Object) JsonPath.read(body, "$.items[0].harnessFindings")).isEqualTo(List.of());
    }

    /** 케이스 7 — 계약이 열거를 늘려도 목록이 무너지지 않는다. */
    @Test
    @DisplayName("미지 블록 종류·미지 정지 사유가 원값으로 통과한다")
    void passesUnknownContractEnums() {
      List<String> checks = EnrichmentFixtures.dropEnumChecks(guideGen());
      try {
        insert(CandidateSeed.waiting(id("a"), ANIME_ID, 1).withUnknownEnums());

        MvcTestResult result = get(uri(ANIME_ID, ""));

        assertThat(result).hasStatusOk();
        assertThat((Object) JsonPath.read(body(result), "$.items[0].blockType"))
            .isEqualTo("eleventh-block");
        assertThat((Object) JsonPath.read(body(result), "$.items[0].harnessStopReason"))
            .isEqualTo("brand_new_reason");
      } finally {
        // 제약을 되세우기 전에 미지값 행을 걷어야 한다 — 남아 있으면 되세우기 자체가 그 행에 걸린다.
        EnrichmentFixtures.clear(guideGen());
        EnrichmentFixtures.restoreEnumChecks(guideGen(), checks);
      }
    }
  }

  @Nested
  @DisplayName("모수와 건수")
  class ScopeAndCount {

    /** 케이스 12 — 빈 큐는 200·빈 목록·0건이다(조회 실패와 상태코드로 갈린다). */
    @Test
    @DisplayName("대기 후보가 0건이면 200과 빈 목록이다")
    void answersEmptyQueueWithTwoHundred() {
      MvcTestResult result = get(uri(ANIME_ID, ""));

      assertThat(result).hasStatusOk();
      assertThat(idsOf(result)).isEmpty();
      assertThat(intAt(result, "$.totalCount")).isZero();
    }

    /** 소화된 후보는 대기 모수를 벗어나 다음 조회에서 사라진다. */
    @Test
    @DisplayName("사람 채택 상태로 전이한 후보는 목록에서 빠진다")
    void excludesCandidatesOutsideTheWaitingState() {
      insert(CandidateSeed.waiting(id("a"), ANIME_ID, 1));
      insert(
          CandidateSeed.waiting(id("b"), ANIME_ID, 2)
              .withState(EnrichmentFixtures.STATE_MANUAL_PROMOTED));

      assertThat(idsOf(get(uri(ANIME_ID, "")))).containsExactly(id("a").toString());
    }

    /** 다른 작품의 후보는 이 작품의 목록에 서지 않는다. */
    @Test
    @DisplayName("경로의 작품으로 모수가 좁혀진다")
    void narrowsToPathAnime() {
      insert(CandidateSeed.waiting(id("a"), ANIME_ID, 1));
      insert(CandidateSeed.waiting(id("b"), OTHER_ANIME_ID, 1));

      assertThat(idsOf(get(uri(ANIME_ID, "")))).containsExactly(id("a").toString());
    }
  }

  @Nested
  @DisplayName("좁히기")
  class Filtering {

    /** 케이스 14 — 회차 구간과 열린 구간. 전체 건수도 좁힌 뒤 값이다. */
    @Test
    @DisplayName("회차 구간이 행과 전체 건수를 함께 좁힌다")
    void narrowsByEpisodeRange() {
      for (int episode = 1; episode <= 7; episode++) {
        insert(CandidateSeed.waiting(UUID.randomUUID(), ANIME_ID, episode));
      }

      MvcTestResult closed = get(uri(ANIME_ID, "?episodeFrom=3&episodeTo=5"));
      assertThat(episodesOf(closed)).containsExactly(3, 4, 5);
      assertThat(intAt(closed, "$.totalCount")).isEqualTo(3);

      assertThat(episodesOf(get(uri(ANIME_ID, "?episodeFrom=6")))).containsExactly(6, 7);
      assertThat(episodesOf(get(uri(ANIME_ID, "?episodeTo=2")))).containsExactly(1, 2);
    }

    /** 케이스 15 — 실재 종류는 그 종류만, 미지 문자열은 400이 아니라 0건이다. */
    @Test
    @DisplayName("블록 종류 좁히기는 미지값도 거절하지 않고 0건으로 답한다")
    void narrowsByBlockTypeWithoutValidating() {
      insert(CandidateSeed.waiting(id("a"), ANIME_ID, 1));
      insert(CandidateSeed.waiting(id("b"), ANIME_ID, 2).withBlockType("timeline"));

      assertThat(idsOf(get(uri(ANIME_ID, "?blockType=timeline"))))
          .containsExactly(id("b").toString());

      MvcTestResult unknown = get(uri(ANIME_ID, "?blockType=no-such-block"));
      assertThat(unknown).hasStatusOk();
      assertThat(idsOf(unknown)).isEmpty();
    }

    /**
     * 케이스 16 — 조건 슬러그 5종 전량.
     *
     * <p>어휘 정본인 enum을 그대로 돌아 SQL 리터럴과의 드리프트를 잡는다. 슬러그가 갈리면 필터가 400이 아니라 <strong>조용히 0건</strong>을
     * 내므로, 값 하나하나가 「그 조건이 거짓인 행만」을 실제로 남기는지 봐야 한다.
     */
    @Test
    @DisplayName("조건 슬러그 다섯이 각각 대응 조건이 거짓인 행만 남긴다")
    void narrowsByEveryFailedConditionSlug() {
      FailedCondition[] conditions = FailedCondition.values();
      for (int index = 0; index < conditions.length; index++) {
        boolean[] flags = new boolean[conditions.length];
        Arrays.fill(flags, true);
        flags[index] = false;
        insert(
            CandidateSeed.waiting(failingCandidate(index), ANIME_ID, index + 1)
                .withConditions(flags[0], flags[1], flags[2], flags[3], flags[4]));
      }
      insert(
          CandidateSeed.waiting(id("f"), ANIME_ID, 9).withConditions(true, true, true, true, true));

      for (int index = 0; index < conditions.length; index++) {
        MvcTestResult result = get(uri(ANIME_ID, "?failedCondition=" + conditions[index].slug()));
        assertThat(idsOf(result))
            .as("%s 는 그 조건이 거짓인 한 건만 남겨야 한다", conditions[index].slug())
            .containsExactly(failingCandidate(index).toString());
      }
    }

    /** 케이스 17 — 어휘 밖 조건 슬러그. */
    @Test
    @DisplayName("무효 조건 슬러그는 400 invalid-query")
    void rejectsUnknownFailedCondition() {
      assertThat(get(uri(ANIME_ID, "?failedCondition=bogus")))
          .hasStatus(HttpStatus.BAD_REQUEST)
          .bodyJson()
          .extractingPath("$.type")
          .isEqualTo("invalid-query");
    }

    /** 케이스 18 — 구간 역순. */
    @Test
    @DisplayName("구간이 역순이면 400 invalid-query")
    void rejectsReversedEpisodeRange() {
      assertThat(get(uri(ANIME_ID, "?episodeFrom=9&episodeTo=2")))
          .hasStatus(HttpStatus.BAD_REQUEST)
          .bodyJson()
          .extractingPath("$.type")
          .isEqualTo("invalid-query");
    }

    /** 케이스 20 — 쪽 파라미터 형식 위반 셋. */
    @Test
    @DisplayName("page=0 · size=0 · page=abc 는 전부 400 invalid-query")
    void rejectsMalformedPageParameters() {
      for (String query : List.of("?page=0", "?size=0", "?page=abc")) {
        assertThat(get(uri(ANIME_ID, query)))
            .as(query)
            .hasStatus(HttpStatus.BAD_REQUEST)
            .bodyJson()
            .extractingPath("$.type")
            .isEqualTo("invalid-query");
      }
    }
  }

  /** 케이스 39 — 이 탭의 경로를 신설하는 것만으로 목록 조회부터 401이다. */
  @Test
  @DisplayName("세션 없이 목록을 조회하면 401 unauthenticated")
  void rejectsUnauthenticatedRead() {
    assertThat(mvc.get().uri(uri(ANIME_ID, "")).exchange())
        .hasStatus(HttpStatus.UNAUTHORIZED)
        .bodyJson()
        .extractingPath("$.type")
        .isEqualTo("unauthenticated");
  }

  private static UUID failingCandidate(int index) {
    return UUID.fromString("00000000-0000-4000-8000-00000000001%d".formatted(index));
  }

  private static UUID id(String suffix) {
    return UUID.fromString("00000000-0000-4000-8000-00000000000" + suffix);
  }

  private static String uri(long animeId, String query) {
    return CANDIDATES.formatted(animeId) + query;
  }

  private void insert(CandidateSeed seed) {
    EnrichmentFixtures.insert(guideGen(), seed);
  }

  private List<String> idsOf(MvcTestResult result) {
    return JsonPath.read(body(result), "$.items[*].candidateId");
  }

  private List<Integer> episodesOf(MvcTestResult result) {
    return JsonPath.read(body(result), "$.items[*].episodeN");
  }

  private static int intAt(MvcTestResult result, String path) {
    return JsonPath.read(body(result), path);
  }

  private static String body(MvcTestResult result) {
    try {
      return result.getResponse().getContentAsString();
    } catch (UnsupportedEncodingException exception) {
      throw new UncheckedIOException(exception);
    }
  }

  /**
   * 방금 발급된 세션.
   *
   * <p>슬라이스가 쓰는 고정 시각을 그대로 쓰면 실제 시계 위에서 이미 만료된 세션이 된다 — 여기서 확인하려는 것은 만료 규칙이 아니라 조회 응답이므로 「지금」 발급한다.
   */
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
