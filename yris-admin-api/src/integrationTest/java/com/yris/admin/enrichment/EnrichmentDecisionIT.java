package com.yris.admin.enrichment;

import static org.assertj.core.api.Assertions.assertThat;

import com.jayway.jsonpath.JsonPath;
import com.yris.admin.crossdb.guidegen.entity.AdminActivityView;
import com.yris.admin.enrichment.EnrichmentFixtures.CandidateSeed;
import com.yris.admin.enrichment.EnrichmentFixtures.CommandRow;
import com.yris.admin.testsupport.AdminSessionTestSupport;
import com.yris.admin.testsupport.PostgresSpringBootTest;
import java.io.UncheckedIOException;
import java.io.UnsupportedEncodingException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

/**
 * 판정 적재·회수와 판정 축을 <strong>실제 계약 함수 위에서</strong> 돌린다(SPEC §4 케이스 6·8~10·22~34·37·38).
 *
 * <p>명령을 직접 삽입하지 않고 HTTP 적재를 태워 만든다 — 계약이 강제하는 형태 규칙(대상 키·교정값 금지·행위자 필수)이 그때만 실제로 검사되기 때문이다. 소화
 * 마킹처럼 어드민 쪽에 쓰기 계약이 없는 상태만 픽스처가 직접 만든다.
 *
 * <p>적재·회수가 남긴 사실은 응답이 아니라 <strong>계약 표면</strong>에서 되읽는다. 성공 응답이 빈 바디라 응답으로는 아무것도 확인할 수 없고, 감사 열에
 * 무엇이 남았는가가 이 슬라이스가 지는 약속이다.
 */
@PostgresSpringBootTest
@AutoConfigureMockMvc
class EnrichmentDecisionIT {

  private static final long ANIME_ID = 21L;
  private static final long OTHER_ANIME_ID = 22L;
  private static final String CANDIDATES = "/v1/anime/%d/enrichment-candidates";
  private static final String DECISIONS = CANDIDATES + "/%s/decisions";
  private static final String DECISION = CANDIDATES + "/%s/decision";

  private static final UUID CANDIDATE = UUID.fromString("00000000-0000-4000-8000-00000000000a");
  private static final UUID OTHER_CANDIDATE =
      UUID.fromString("00000000-0000-4000-8000-00000000000b");

  @Autowired private MockMvcTester mvc;

  @Autowired
  @Qualifier("guideGenDataSource")
  private DataSource guideGenDataSource;

  @BeforeEach
  void seedCandidate() {
    EnrichmentFixtures.insert(guideGen(), CandidateSeed.waiting(CANDIDATE, ANIME_ID, 1));
  }

  @AfterEach
  void clearFixtures() {
    EnrichmentFixtures.clear(guideGen());
  }

  @Nested
  @DisplayName("판정 적재")
  class Enqueue {

    /** 케이스 22 — 승격은 사유가 없어도 통과하고, 계약 인자의 교정값·사유가 비어 있다. */
    @Test
    @DisplayName("사유 없는 승격이 200 빈 바디로 끝나고 명령 1건이 선다")
    void enqueuesPromoteWithoutReason() {
      MvcTestResult result = promote(CANDIDATE, null);

      assertThat(result).hasStatusOk();
      assertThat(body(result)).isEmpty();
      assertThat(decisions(CANDIDATE))
          .singleElement()
          .satisfies(
              command -> {
                assertThat(command.commandType()).isEqualTo("enrich_promote");
                assertThat(command.correction()).isNull();
                assertThat(command.reason()).isNull();
              });
    }

    /** 케이스 23 · 37 — 사유는 감사 열에 그대로 남고 행위자는 세션 이름이다. */
    @Test
    @DisplayName("승격 사유와 세션 이름이 명령 행에 남는다")
    void carriesReasonAndSessionActor() {
      promote(CANDIDATE, "자동 통과선에 못 미쳤지만 사실이 맞다");

      assertThat(decisions(CANDIDATE))
          .singleElement()
          .satisfies(
              command -> {
                assertThat(command.reason()).isEqualTo("자동 통과선에 못 미쳤지만 사실이 맞다");
                assertThat(command.actorName()).isEqualTo(AdminSessionTestSupport.ACCOUNT_ID);
              });
    }

    /** 케이스 24 — 반려의 사유 관문. 계약을 부르지 않는다. */
    @Test
    @DisplayName("사유 없는 반려와 공백뿐인 반려는 400이고 계약을 부르지 않는다")
    void rejectsRejectWithoutReason() {
      for (String bodyJson :
          List.of("{\"decision\":\"reject\"}", "{\"decision\":\"reject\",\"reason\":\"   \"}")) {
        assertThat(post(uri(DECISIONS, ANIME_ID, CANDIDATE), bodyJson))
            .as(bodyJson)
            .hasStatus(HttpStatus.BAD_REQUEST)
            .bodyJson()
            .extractingPath("$.type")
            .isEqualTo("invalid-request");
      }
      assertThat(decisions(CANDIDATE)).isEmpty();
    }

    /** 케이스 25 — 반려는 사유와 함께라면 통과한다. */
    @Test
    @DisplayName("사유를 실은 반려가 200이고 명령에 그 사유가 남는다")
    void enqueuesRejectWithReason() {
      MvcTestResult result =
          post(
              uri(DECISIONS, ANIME_ID, CANDIDATE),
              "{\"decision\":\"reject\",\"reason\":\"근거 줄이 본문과 어긋난다\"}");

      assertThat(result).hasStatusOk();
      assertThat(decisions(CANDIDATE))
          .singleElement()
          .satisfies(
              command -> {
                assertThat(command.commandType()).isEqualTo("enrich_reject");
                assertThat(command.reason()).isEqualTo("근거 줄이 본문과 어긋난다");
              });
    }

    /** 케이스 26 — 어휘 밖 판정값과 누락. */
    @Test
    @DisplayName("판정값이 무효이거나 없으면 400이고 계약을 부르지 않는다")
    void rejectsUnknownDecisionValue() {
      for (String bodyJson : List.of("{\"decision\":\"approve\"}", "{}")) {
        assertThat(post(uri(DECISIONS, ANIME_ID, CANDIDATE), bodyJson))
            .as(bodyJson)
            .hasStatus(HttpStatus.BAD_REQUEST)
            .bodyJson()
            .extractingPath("$.type")
            .isEqualTo("invalid-request");
      }
      assertThat(decisions(CANDIDATE)).isEmpty();
    }

    /** 케이스 27 · 37 — 교정값·수리 지침·행위자를 실어 보내도 통로가 없다. */
    @Test
    @DisplayName("본문의 교정값·지침·행위자 칸은 계약 인자에 실리지 않는다")
    void ignoresFieldsWithoutAChannel() {
      MvcTestResult result =
          post(
              uri(DECISIONS, ANIME_ID, CANDIDATE),
              """
              {"decision":"promote","correction":{"display_ko":"침입"},\
              "instruction":"다시 뽑아라","actorName":"남의이름"}""");

      assertThat(result).hasStatusOk();
      assertThat(decisions(CANDIDATE))
          .singleElement()
          .satisfies(
              command -> {
                assertThat(command.correction()).isNull();
                assertThat(command.actorName()).isEqualTo(AdminSessionTestSupport.ACCOUNT_ID);
              });
    }

    /** 케이스 28 — 실존·작품 일치·대기 모수 셋이 한 판정으로 닫힌다. */
    @Test
    @DisplayName("없는 후보 · 다른 작품의 후보 · 큐를 벗어난 후보는 전부 404")
    void rejectsCandidatesOutsideTheWaitingScope() {
      EnrichmentFixtures.insert(
          guideGen(), CandidateSeed.waiting(OTHER_CANDIDATE, OTHER_ANIME_ID, 1));
      UUID promoted = UUID.fromString("00000000-0000-4000-8000-00000000000c");
      EnrichmentFixtures.insert(
          guideGen(),
          CandidateSeed.waiting(promoted, ANIME_ID, 2)
              .withState(EnrichmentFixtures.STATE_MANUAL_PROMOTED));

      for (UUID candidateId :
          List.of(
              UUID.fromString("00000000-0000-4000-8000-0000000000ff"), OTHER_CANDIDATE, promoted)) {
        assertThat(promote(candidateId, null))
            .as("%s", candidateId)
            .hasStatus(HttpStatus.NOT_FOUND)
            .bodyJson()
            .extractingPath("$.type")
            .isEqualTo("not-found");
      }
      assertThat(decisions(OTHER_CANDIDATE)).isEmpty();
      assertThat(decisions(promoted)).isEmpty();
    }

    /** 케이스 29 — 재판정 방어. 앞서 적재한 명령은 그대로 1건이다. */
    @Test
    @DisplayName("미소화 승격이 걸린 후보에 반려를 적재하면 409 decision-pending")
    void blocksSecondDecision() {
      promote(CANDIDATE, null);

      assertThat(
              post(
                  uri(DECISIONS, ANIME_ID, CANDIDATE),
                  "{\"decision\":\"reject\",\"reason\":\"역시 아니다\"}"))
          .hasStatus(HttpStatus.CONFLICT)
          .bodyJson()
          .extractingPath("$.type")
          .isEqualTo("decision-pending");
      assertThat(decisions(CANDIDATE)).hasSize(1);
    }
  }

  @Nested
  @DisplayName("판정 회수")
  class Cancel {

    /** 케이스 30 · 38 — 미소화 명령을 거두고 취소 스탬프가 남는다. 재조회의 판정 축이 되돌아온다. */
    @Test
    @DisplayName("미소화 승격이 회수되고 카드가 대기 후보로 돌아온다")
    void withdrawsOpenDecision() {
      promote(CANDIDATE, null);

      assertThat(cancel(CANDIDATE, null)).hasStatusOk();

      assertThat(decisions(CANDIDATE))
          .singleElement()
          .satisfies(
              command -> {
                assertThat(command.activityState()).isEqualTo(AdminActivityView.STATE_CANCELED);
                assertThat(command.canceledBy()).isEqualTo(AdminSessionTestSupport.ACCOUNT_ID);
                assertThat(command.canceledAt()).isNotNull();
              });
      assertThat(axisOf(CANDIDATE)).isEqualTo("none");
    }

    /** 케이스 31 — 취소 사유는 선택이고, 실렸을 때만 명령 행에 남는다. */
    @Test
    @DisplayName("사유를 실은 회수만 취소 사유가 남고 생략한 회수도 200이다")
    void keepsCancelReasonOnlyWhenGiven() {
      promote(CANDIDATE, null);
      assertThat(cancel(CANDIDATE, "잘못 눌렀다")).hasStatusOk();
      assertThat(decisions(CANDIDATE).getFirst().cancelReason()).isEqualTo("잘못 눌렀다");

      UUID second = UUID.fromString("00000000-0000-4000-8000-00000000000d");
      EnrichmentFixtures.insert(guideGen(), CandidateSeed.waiting(second, ANIME_ID, 2));
      promote(second, null);
      assertThat(cancel(second, null)).hasStatusOk();
      assertThat(decisions(second).getFirst().cancelReason()).isNull();
    }

    /** 케이스 32 — 소화분은 회수 대상이 아니다. */
    @Test
    @DisplayName("이미 소화된 판정에 회수를 걸면 409 command-consumed")
    void rejectsConsumedDecision() {
      promote(CANDIDATE, null);
      EnrichmentFixtures.markFulfilled(guideGen(), CANDIDATE);

      assertThat(cancel(CANDIDATE, null))
          .hasStatus(HttpStatus.CONFLICT)
          .bodyJson()
          .extractingPath("$.type")
          .isEqualTo("command-consumed");
    }

    /** 케이스 33 — 취소분과 판정 없음은 둘 다 멱등 갈래다. */
    @Test
    @DisplayName("이미 취소된 판정과 판정 0건은 둘 다 200이고 새 스탬프가 없다")
    void answersIdempotentBranchesWithTwoHundred() {
      assertThat(cancel(CANDIDATE, null)).hasStatusOk();
      assertThat(decisions(CANDIDATE)).isEmpty();

      promote(CANDIDATE, null);
      cancel(CANDIDATE, "첫 취소");
      OffsetDateTime firstStamp = decisions(CANDIDATE).getFirst().canceledAt();

      assertThat(cancel(CANDIDATE, "두 번째 취소")).hasStatusOk();
      assertThat(decisions(CANDIDATE))
          .singleElement()
          .satisfies(
              command -> {
                assertThat(command.canceledAt()).isEqualTo(firstStamp);
                assertThat(command.cancelReason()).isEqualTo("첫 취소");
              });
    }

    /** 케이스 34 — 이력이 섞여도 거두는 것은 미소화 1건이고 옛 스탬프는 그대로다. */
    @Test
    @DisplayName("취소된 승격 뒤에 선 반려만 회수되고 앞 스탬프는 불변이다")
    void withdrawsOnlyTheOpenCommand() {
      promote(CANDIDATE, null);
      cancel(CANDIDATE, "첫 취소");
      OffsetDateTime firstStamp = decisions(CANDIDATE).getFirst().canceledAt();
      post(uri(DECISIONS, ANIME_ID, CANDIDATE), "{\"decision\":\"reject\",\"reason\":\"틀렸다\"}");

      assertThat(cancel(CANDIDATE, "두 번째 취소")).hasStatusOk();

      List<CommandRow> commands = decisions(CANDIDATE);
      assertThat(commands).hasSize(2);
      assertThat(commands)
          .allSatisfy(
              command ->
                  assertThat(command.activityState()).isEqualTo(AdminActivityView.STATE_CANCELED));
      assertThat(commands)
          .filteredOn(command -> "enrich_promote".equals(command.commandType()))
          .singleElement()
          .satisfies(
              command -> {
                assertThat(command.canceledAt()).isEqualTo(firstStamp);
                assertThat(command.cancelReason()).isEqualTo("첫 취소");
              });
      assertThat(commands)
          .filteredOn(command -> "enrich_reject".equals(command.commandType()))
          .singleElement()
          .satisfies(command -> assertThat(command.cancelReason()).isEqualTo("두 번째 취소"));
    }

    /** 다른 작품의 후보를 지목한 회수는 넷째 갈래를 만들지 않는다. */
    @Test
    @DisplayName("다른 작품의 후보를 지목하면 아무 것도 바꾸지 않고 200으로 닫힌다")
    void staysInsideTheWorkspace() {
      EnrichmentFixtures.insert(
          guideGen(), CandidateSeed.waiting(OTHER_CANDIDATE, OTHER_ANIME_ID, 1));
      MvcTestResult enqueued =
          post(uri(DECISIONS, OTHER_ANIME_ID, OTHER_CANDIDATE), "{\"decision\":\"promote\"}");
      assertThat(enqueued).hasStatusOk();

      assertThat(cancelAt(ANIME_ID, OTHER_CANDIDATE, null)).hasStatusOk();

      assertThat(decisions(OTHER_CANDIDATE))
          .singleElement()
          .satisfies(
              command ->
                  assertThat(command.activityState()).isEqualTo(AdminActivityView.STATE_OPEN));
    }
  }

  @Nested
  @DisplayName("판정 축")
  class DecisionAxis {

    /** 케이스 8 — 판정 명령이 없으면 none. */
    @Test
    @DisplayName("판정 명령이 0건이면 판정 축은 none")
    void answersNoneWithoutCommands() {
      assertThat(axisOf(CANDIDATE)).isEqualTo("none");
    }

    /** 케이스 9 — 미소화 승격·반려가 각각 그 값으로 선다. */
    @Test
    @DisplayName("미소화 승격은 promote, 미소화 반려는 reject")
    void reflectsOpenDecisions() {
      promote(CANDIDATE, null);
      assertThat(axisOf(CANDIDATE)).isEqualTo("promote");

      UUID second = UUID.fromString("00000000-0000-4000-8000-00000000000e");
      EnrichmentFixtures.insert(guideGen(), CandidateSeed.waiting(second, ANIME_ID, 2));
      post(uri(DECISIONS, ANIME_ID, second), "{\"decision\":\"reject\",\"reason\":\"아니다\"}");
      assertThat(axisOf(second)).isEqualTo("reject");
    }

    /** 케이스 6 · 10 — 축이 다른 후보로 새지 않고, 소화분·취소분은 축을 세우지 않는다. */
    @Test
    @DisplayName("다른 후보의 미소화 · 자기 소화분 · 자기 취소분은 셋 다 none")
    void isolatesTheAxis() {
      UUID consumed = UUID.fromString("00000000-0000-4000-8000-00000000000f");
      UUID canceled = UUID.fromString("00000000-0000-4000-8000-000000000010");
      EnrichmentFixtures.insert(guideGen(), CandidateSeed.waiting(consumed, ANIME_ID, 2));
      EnrichmentFixtures.insert(guideGen(), CandidateSeed.waiting(canceled, ANIME_ID, 3));

      promote(CANDIDATE, null);
      promote(consumed, null);
      EnrichmentFixtures.markFulfilled(guideGen(), consumed);
      promote(canceled, null);
      cancel(canceled, null);

      assertThat(axisOf(consumed)).isEqualTo("none");
      assertThat(axisOf(canceled)).isEqualTo("none");
      assertThat(axisOf(CANDIDATE)).as("자기 미소화 명령은 그대로 선다").isEqualTo("promote");
    }

    /** 케이스 6 — 판정이 걸린 카드에도 작품 축과 명령 번호가 실리지 않는다. */
    @Test
    @DisplayName("판정이 걸린 카드도 18칸 그대로다")
    void carriesNoAnimeIdOrCommandId() {
      promote(CANDIDATE, null);

      Map<String, Object> row = JsonPath.read(list(), "$.items[0]");

      assertThat(row).doesNotContainKeys("animeId", "commandId");
      assertThat(row).hasSize(18);
    }
  }

  private String axisOf(UUID candidateId) {
    return JsonPath.read(
            list(), "$.items[?(@.candidateId == '%s')].decision".formatted(candidateId))
        .toString()
        .replaceAll("[\\[\\]\"]", "");
  }

  private String list() {
    MvcTestResult result = mvc.get().uri(uri(CANDIDATES, ANIME_ID)).session(session()).exchange();
    assertThat(result).hasStatusOk();
    return body(result);
  }

  private MvcTestResult promote(UUID candidateId, String reason) {
    String bodyJson =
        reason == null
            ? "{\"decision\":\"promote\"}"
            : "{\"decision\":\"promote\",\"reason\":\"%s\"}".formatted(reason);
    return post(uri(DECISIONS, ANIME_ID, candidateId), bodyJson);
  }

  private MvcTestResult cancel(UUID candidateId, String reason) {
    return cancelAt(ANIME_ID, candidateId, reason);
  }

  private MvcTestResult cancelAt(long animeId, UUID candidateId, String reason) {
    String bodyJson = reason == null ? null : "{\"reason\":\"%s\"}".formatted(reason);
    var request =
        mvc.method(HttpMethod.DELETE)
            .uri(uri(DECISION, animeId, candidateId))
            .session(session())
            .contentType(MediaType.APPLICATION_JSON);
    return bodyJson == null ? request.exchange() : request.content(bodyJson).exchange();
  }

  private MvcTestResult post(String uri, String bodyJson) {
    return mvc.post()
        .uri(uri)
        .session(session())
        .contentType(MediaType.APPLICATION_JSON)
        .content(bodyJson)
        .exchange();
  }

  private List<CommandRow> decisions(UUID candidateId) {
    return EnrichmentFixtures.findDecisions(guideGen(), candidateId);
  }

  private static String uri(String template, long animeId) {
    return template.formatted(animeId);
  }

  private static String uri(String template, long animeId, UUID candidateId) {
    return template.formatted(animeId, candidateId);
  }

  private static String body(MvcTestResult result) {
    try {
      return result.getResponse().getContentAsString();
    } catch (UnsupportedEncodingException exception) {
      throw new UncheckedIOException(exception);
    }
  }

  /** 방금 발급된 세션 — 여기서 확인하려는 것은 만료 규칙이 아니라 적재·회수의 결과다. */
  private org.springframework.mock.web.MockHttpSession session() {
    return AdminSessionTestSupport.authenticatedSession(
        AdminSessionTestSupport.ACCOUNT_ID, Instant.now());
  }

  private JdbcClient guideGen() {
    return JdbcClient.create(guideGenDataSource);
  }
}
