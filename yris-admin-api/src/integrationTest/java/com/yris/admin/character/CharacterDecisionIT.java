package com.yris.admin.character;

import static org.assertj.core.api.Assertions.assertThat;

import com.jayway.jsonpath.JsonPath;
import com.yris.admin.activity.ActivityFixtures;
import com.yris.admin.activity.ActivityFixtures.CommandSeed;
import com.yris.admin.testsupport.AdminSessionTestSupport;
import com.yris.admin.testsupport.PostgresSpringBootTest;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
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
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

/**
 * 결정 적재·취소를 <strong>실제 계약 함수 위에서</strong> 돌린다(SPEC-FDH-355-identity-api 케이스 6~15).
 *
 * <p>함수를 가짜로 갈아 끼우지 않는다. 대기 중·거부·형태 위반 세 머리말은 계약 함수 안에서만 나오고, 그 문면이 이쪽 응답 코드로 바르게 접히는지가 이 슬라이스의
 * 약속이다. 계약을 부르기 전에 갈라야 하는 거절(케이스 7·8·9)은 거꾸로 «명령 표에 아무것도 남지 않았다»로 확인한다.
 */
@PostgresSpringBootTest
@AutoConfigureMockMvc
class CharacterDecisionIT {

  private static final long ANIME = 18L;
  private static final String ACTOR = AdminSessionTestSupport.ACCOUNT_ID;
  private static final String EMILIA = "18:character:emilia";
  private static final String SATELLA = "18:character:satella";
  private static final String LUFFY = "21:character:luffy";
  private static final String EMILIA_CAST = "88572";
  private static final String SATELLA_CAST = "88573";

  @Autowired private MockMvcTester mvc;

  @Autowired
  @Qualifier("guideGenDataSource")
  private DataSource guideGenDataSource;

  /** 작품 18 — 묶이지 않은 두 인물과 각자의 출연 목록 행, emilia의 초상. 작품 21에 luffy 하나. */
  @BeforeEach
  void seedAnime() {
    JdbcClient client = guideGen();
    CharacterFixtures.character(client, ANIME, EMILIA);
    CharacterFixtures.character(client, ANIME, SATELLA);
    CharacterFixtures.character(client, 21L, LUFFY);
    CharacterFixtures.cast(client, ANIME, "emilia", EMILIA_CAST, "Emilia");
    CharacterFixtures.cast(client, ANIME, "satella", SATELLA_CAST, "Satella");
    CharacterFixtures.portrait(client, ANIME, "emilia", EMILIA_CAST, "characters/18/88572.webp");
  }

  @AfterEach
  void clearFixtures() {
    CharacterFixtures.clear(guideGen());
  }

  @Nested
  @DisplayName("적재")
  class Enqueue {

    /** 케이스 6 — 묶기 판정은 간선을 실제로 적어 보고 되돌린다. 적재가 묶음을 바꾸면 안 된다. */
    @Test
    @DisplayName("묶기는 200과 명령 번호이고 계약에 대상 · 교정값 · 사유 · 세션 이름이 실린다")
    void enqueuesMerge() {
      MvcTestResult result =
          enqueue(
              """
              {"commandType": "entity_merge", "entityId": "%s", "into": "%s",
               "reason": "  1~3화 가명 "}
              """
                  .formatted(SATELLA, EMILIA));

      assertThat(result).hasStatusOk().bodyJson().extractingPath("$.commandId").isNotNull();
      Map<String, Object> row = commandRow(commandIdOf(result));
      assertThat(row)
          .containsEntry("command_type", "entity_merge")
          .containsEntry("anime_id", ANIME)
          .containsEntry("entity_id", SATELLA)
          .containsEntry("into", EMILIA)
          .containsEntry("reason", "1~3화 가명")
          .containsEntry("actor_name", ACTOR);
      assertThat(mergedIntoOf(SATELLA)).as("적재는 묶음을 바꾸지 않는다").isNull();
    }

    /** 초상 대상 키의 작품 번호는 계약이 JSON 숫자로만 받는다 — 글자로 실리면 형태 위반이다. */
    @Test
    @DisplayName("초상 공개 회차는 작품 번호를 숫자로 싣고 적재된다")
    void enqueuesPortraitReveal() {
      MvcTestResult result =
          enqueue(
              """
              {"commandType": "portrait_reveal", "castId": "%s", "revealFrom": 3,
               "reason": "3화부터 얼굴"}
              """
                  .formatted(EMILIA_CAST));

      assertThat(result).hasStatusOk();
      assertThat(commandRow(commandIdOf(result)))
          .containsEntry("command_type", "portrait_reveal")
          .containsEntry("anime_id_type", "number")
          .containsEntry("cast_id", EMILIA_CAST)
          .containsEntry("correction", "{\"reveal_from\": 3}");
    }

    /** 케이스 7. */
    @Test
    @DisplayName("사유가 공백뿐이면 400이고 계약을 부르지 않는다")
    void rejectsBlankReason() {
      assertThat(
              enqueue(
                  """
                  {"commandType": "entity_unmerge", "entityId": "%s", "reason": "  "}
                  """
                      .formatted(SATELLA)))
          .hasStatus(400)
          .bodyJson()
          .extractingPath("$.type")
          .isEqualTo("invalid-request");
      assertThat(commandCount()).isZero();
    }

    /** 케이스 8 — luffy는 실재한다. 거절의 근거는 부재가 아니라 경로의 작품이다. */
    @Test
    @DisplayName("경로 작품의 인물이 아닌 엔티티는 400이고 계약을 부르지 않는다")
    void rejectsForeignEntity() {
      assertThat(
              enqueue(
                  """
                  {"commandType": "cast_designate", "entityId": "%s", "castId": "none",
                   "reason": "출연 목록에 없다"}
                  """
                      .formatted(LUFFY)))
          .hasStatus(400)
          .bodyJson()
          .extractingPath("$.type")
          .isEqualTo("invalid-request");
      assertThat(commandCount()).isZero();
    }

    /** 케이스 9. */
    @Test
    @DisplayName("유형에 없는 필드가 실리면 400이다")
    void rejectsFieldOutsideType() {
      assertThat(
              enqueue(
                  """
                  {"commandType": "entity_unmerge", "entityId": "%s", "into": "%s",
                   "reason": "잘못 묶임"}
                  """
                      .formatted(SATELLA, EMILIA)))
          .hasStatus(400)
          .bodyJson()
          .extractingPath("$.detail")
          .asString()
          .contains("into");
      assertThat(commandCount()).isZero();
    }

    /** 케이스 10 — 화면이 걸린 줄을 찾아 취소를 안내하려면 그 명령 번호가 필드로 와야 한다. */
    @Test
    @DisplayName("같은 대상의 같은 계열 결정이 대기 중이면 409 decision-pending과 걸린 명령 번호다")
    void rejectsWhilePending() {
      UUID pending =
          CharacterFixtures.enqueue(
              guideGen(),
              "cast_designate",
              "{\"entity_id\": \"%s\"}".formatted(EMILIA),
              "{\"cast_id\": \"%s\"}".formatted(EMILIA_CAST),
              "본명 짝",
              "admin-other");

      assertThat(
              enqueue(
                  """
                  {"commandType": "cast_designate", "entityId": "%s", "castId": "%s",
                   "reason": "다른 짝"}
                  """
                      .formatted(EMILIA, SATELLA_CAST)))
          .hasStatus(409)
          .bodyJson()
          .satisfies(
              body -> {
                assertThat(body).extractingPath("$.type").isEqualTo("decision-pending");
                assertThat(body).extractingPath("$.pendingCommandId").isEqualTo(pending.toString());
                assertThat(body).extractingPath("$.detail").isEqualTo(pending.toString());
              });
      assertThat(commandCount()).isEqualTo(1);
    }

    /** 케이스 11 — 순환 판정은 병합 간선 트리거가 하고, 계약이 그 문면을 사람이 읽는 문장으로 바꾼다. */
    @Test
    @DisplayName("계약이 거부하면 409 contract-rejected이고 detail은 머리말 뒤 문장이다")
    void relaysContractRejection() {
      CharacterFixtures.merge(guideGen(), SATELLA, EMILIA, "admin", false);

      assertThat(
              enqueue(
                  """
                  {"commandType": "entity_merge", "entityId": "%s", "into": "%s",
                   "reason": "거꾸로 묶기"}
                  """
                      .formatted(EMILIA, SATELLA)))
          .hasStatus(409)
          .bodyJson()
          .satisfies(
              body -> {
                assertThat(body).extractingPath("$.type").isEqualTo("contract-rejected");
                assertThat(body)
                    .extractingPath("$.detail")
                    .isEqualTo("이미 이 인물의 무리 안에 있는 인물로는 묶을 수 없다(순환)");
              });
      assertThat(commandCount()).isZero();
    }

    /** 케이스 12 — 회차 하한은 이쪽이 두 벌로 갖지 않는다. 계약의 형태 위반이 그대로 400이 된다. */
    @Test
    @DisplayName("계약의 형태 위반은 400 invalid-request다")
    void relaysShapeViolation() {
      assertThat(
              enqueue(
                  """
                  {"commandType": "portrait_reveal", "castId": "%s", "revealFrom": 0,
                   "reason": "처음부터"}
                  """
                      .formatted(EMILIA_CAST)))
          .hasStatus(400)
          .bodyJson()
          .satisfies(
              body -> {
                assertThat(body).extractingPath("$.type").isEqualTo("invalid-request");
                assertThat(body)
                    .extractingPath("$.detail")
                    .asString()
                    .startsWith("reveal_from은 1 이상의 정수다");
              });
      assertThat(commandCount()).isZero();
    }
  }

  /** 회차 기준 나누기 두 유형(SPEC-FDH-355-split 케이스 1~3 · 13) — 계약 판정은 실제 함수 위에서 본다. */
  @Nested
  @DisplayName("나누기")
  class Splitting {

    private static final String SATELLA_14 = SATELLA + "~14";

    /** 케이스 1 — 적재 시점에 규칙이 없으니 전 값은 비어 있다. */
    @Test
    @DisplayName("나누기는 200이고 계약에 {entity_id} · {from_episode}가 실린다")
    void enqueuesSplit() {
      MvcTestResult result =
          enqueue(
              """
              {"commandType": "entity_split", "entityId": "%s", "fromEpisode": 14,
               "reason": "14화부터 질투의 마녀"}
              """
                  .formatted(SATELLA));

      assertThat(result).hasStatusOk();
      assertThat(commandRow(commandIdOf(result)))
          .containsEntry("command_type", "entity_split")
          .containsEntry("entity_id", SATELLA)
          .containsEntry("correction", "{\"from_episode\": 14}")
          .containsEntry("prior", null)
          .containsEntry("actor_name", ACTOR);
    }

    @Test
    @DisplayName("나누기 해제는 200이고 적재 시점의 규칙이 전 값으로 남는다")
    void enqueuesSplitClear() {
      seedRule();

      MvcTestResult result =
          enqueue(
              """
              {"commandType": "entity_split_clear", "entityId": "%s", "reason": "자동 판정으로"}
              """
                  .formatted(SATELLA));

      assertThat(result).hasStatusOk();
      assertThat(commandRow(commandIdOf(result)))
          .containsEntry("command_type", "entity_split_clear")
          .containsEntry("correction", null)
          .containsEntry(
              "prior", "{\"from_episode\": 14, \"split_entity_id\": \"%s\"}".formatted(SATELLA_14));
    }

    /** 케이스 3 — 규칙은 엔티티당 하나다. 바꾸려면 해제 뒤 다시 나눈다. */
    @Test
    @DisplayName("이미 나뉜 엔티티를 다시 나누면 409 contract-rejected다")
    void rejectsSplitOfSplitEntity() {
      seedRule();

      assertThat(split(SATELLA, "20"))
          .hasStatus(409)
          .bodyJson()
          .satisfies(
              body -> {
                assertThat(body).extractingPath("$.type").isEqualTo("contract-rejected");
                assertThat(body)
                    .extractingPath("$.detail")
                    .isEqualTo("이미 나뉘어 있다 — 먼저 나누기를 해제한다: " + SATELLA);
              });
      assertThat(commandCount()).isZero();
    }

    @Test
    @DisplayName("규칙이 없는 엔티티의 나누기 해제는 409 contract-rejected다")
    void rejectsClearWithoutRule() {
      assertThat(
              enqueue(
                  """
                  {"commandType": "entity_split_clear", "entityId": "%s", "reason": "해제"}
                  """
                      .formatted(SATELLA)))
          .hasStatus(409)
          .bodyJson()
          .extractingPath("$.detail")
          .isEqualTo("나누기 규칙이 없어 해제할 것이 없다: " + SATELLA);
    }

    /** 케이스 2 — 1화 기준이면 앞에 남는 회차가 없다. 하한은 계약 한 곳에 있다. */
    @Test
    @DisplayName("기준 회차 1은 계약의 형태 위반 400이다")
    void rejectsFirstEpisode() {
      assertThat(split(SATELLA, "1"))
          .hasStatus(400)
          .bodyJson()
          .satisfies(
              body -> {
                assertThat(body).extractingPath("$.type").isEqualTo("invalid-request");
                assertThat(body).extractingPath("$.detail").asString().startsWith("기준 회차는 2화 이상이다");
              });
      assertThat(commandCount()).isZero();
    }

    /** 케이스 13 — 기준 회차가 없거나 다른 유형의 칸이 섞이면 계약을 부르지 않는다. */
    @Test
    @DisplayName("기준 회차가 없거나 묶을 대상이 섞이면 400이고 계약을 부르지 않는다")
    void rejectsBodyBeforeContract() {
      assertThat(
              enqueue(
                  """
                  {"commandType": "entity_split", "entityId": "%s", "reason": "나누기"}
                  """
                      .formatted(SATELLA)))
          .hasStatus(400)
          .bodyJson()
          .extractingPath("$.detail")
          .asString()
          .contains("fromEpisode");
      assertThat(
              enqueue(
                  """
                  {"commandType": "entity_split", "entityId": "%s", "fromEpisode": 14,
                   "into": "%s", "reason": "나누기"}
                  """
                      .formatted(SATELLA, EMILIA)))
          .hasStatus(400)
          .bodyJson()
          .extractingPath("$.detail")
          .asString()
          .contains("into");
      assertThat(commandCount()).isZero();
    }

    /** 나누기와 해제는 한 계열이다 — 같은 대상에 함께 대기할 수 없다. */
    @Test
    @DisplayName("나누기가 대기 중인 엔티티의 해제는 409 decision-pending이다")
    void rejectsClearWhileSplitPending() {
      UUID pending =
          CharacterFixtures.enqueue(
              guideGen(),
              "entity_split",
              "{\"entity_id\": \"%s\"}".formatted(SATELLA),
              "{\"from_episode\": 14}",
              "14화부터",
              "admin-other");

      assertThat(
              enqueue(
                  """
                  {"commandType": "entity_split_clear", "entityId": "%s", "reason": "취소 대신"}
                  """
                      .formatted(SATELLA)))
          .hasStatus(409)
          .bodyJson()
          .extractingPath("$.pendingCommandId")
          .isEqualTo(pending.toString());
    }

    /** satella를 14화 기준으로 나눈 규칙 — 새 인물은 소화기가 만드는 이름 그대로다. */
    private void seedRule() {
      CharacterFixtures.character(guideGen(), ANIME, SATELLA_14);
      CharacterFixtures.split(guideGen(), ANIME, SATELLA, 14, SATELLA_14);
    }

    private MvcTestResult split(String entityId, String fromEpisode) {
      return enqueue(
          """
          {"commandType": "entity_split", "entityId": "%s", "fromEpisode": %s, "reason": "나누기"}
          """
              .formatted(entityId, fromEpisode));
    }
  }

  @Nested
  @DisplayName("취소")
  class Cancel {

    /** 케이스 13. */
    @Test
    @DisplayName("반영 대기 결정은 200으로 취소되고 계약에 사유와 세션 이름이 실린다")
    void cancelsPendingDecision() {
      UUID commandId = pendingUnmerge();

      assertThat(cancel(ANIME, commandId.toString(), "{\"reason\": \" 잘못 고름 \"}")).hasStatusOk();
      assertThat(cancelStampOf(commandId))
          .containsEntry("cancel_reason", "잘못 고름")
          .containsEntry("canceled_by", ACTOR);
    }

    @Test
    @DisplayName("사유가 없거나 공백뿐이면 400이고 취소되지 않는다")
    void rejectsBlankReason() {
      UUID commandId = pendingUnmerge();

      assertThat(cancel(ANIME, commandId.toString(), "{\"reason\": \"  \"}"))
          .hasStatus(400)
          .bodyJson()
          .extractingPath("$.type")
          .isEqualTo("invalid-request");
      assertThat(cancel(ANIME, commandId.toString(), null)).hasStatus(400);
      assertThat(cancelStampOf(commandId)).containsEntry("canceled_by", null);
    }

    /** 케이스 14 — 이미 반영된 결정은 되돌리는 결정을 새로 내야 한다. 화면이 이 코드로 그 안내를 띄운다. */
    @Test
    @DisplayName("반영된 결정은 409 command-consumed다")
    void rejectsFulfilledDecision() {
      UUID commandId = pendingUnmerge();
      CharacterFixtures.markFulfilled(guideGen(), commandId);

      assertThat(cancel(ANIME, commandId.toString(), "{\"reason\": \"취소\"}"))
          .hasStatus(409)
          .bodyJson()
          .extractingPath("$.type")
          .isEqualTo("command-consumed");
      assertThat(cancelStampOf(commandId)).containsEntry("canceled_by", null);
    }

    /** 케이스 15 — 같은 인물을 겨눈 글로서리 교정이라도 이 경로의 대상이 아니다. */
    @Test
    @DisplayName("등장인물 결정이 아닌 명령은 404 not-found다")
    void rejectsOtherCommandType() {
      UUID commandId = UUID.randomUUID();
      ActivityFixtures.insert(
          guideGen(),
          CommandSeed.open(
              commandId,
              ANIME,
              "glossary_correct",
              "{\"lang\": \"ko\", \"entity_id\": \"%s\"}".formatted(EMILIA),
              "admin-other",
              OffsetDateTime.of(2026, 10, 1, 0, 0, 0, 0, ZoneOffset.UTC)));

      assertThat(cancel(ANIME, commandId.toString(), "{\"reason\": \"취소\"}"))
          .hasStatus(404)
          .bodyJson()
          .extractingPath("$.type")
          .isEqualTo("not-found");
      assertThat(cancelStampOf(commandId)).containsEntry("canceled_by", null);
    }

    @Test
    @DisplayName("다른 작품의 결정은 404 not-found다")
    void rejectsOtherAnimeDecision() {
      UUID commandId =
          CharacterFixtures.enqueue(
              guideGen(),
              "cast_designate",
              "{\"entity_id\": \"%s\"}".formatted(LUFFY),
              "{\"cast_id\": \"none\"}",
              "출연 목록에 없다",
              "admin-other");

      assertThat(cancel(ANIME, commandId.toString(), "{\"reason\": \"취소\"}")).hasStatus(404);
      assertThat(cancelStampOf(commandId)).containsEntry("canceled_by", null);
    }

    /** 재취소도 성공이다 — 실패로 돌리면 두 번 누른 취소가 오류가 된다. 최초 스탬프는 바뀌지 않는다. */
    @Test
    @DisplayName("이미 취소된 결정에 다시 취소를 걸어도 200이고 스탬프가 유지된다")
    void allowsRepeatedCancel() {
      UUID commandId = pendingUnmerge();
      assertThat(cancel(ANIME, commandId.toString(), "{\"reason\": \"첫 취소\"}")).hasStatusOk();

      assertThat(cancel(ANIME, commandId.toString(), "{\"reason\": \"둘째 취소\"}")).hasStatusOk();
      assertThat(cancelStampOf(commandId)).containsEntry("cancel_reason", "첫 취소");
    }

    @Test
    @DisplayName("명령 번호 형식이 어긋나면 400 invalid-request다")
    void rejectsMalformedCommandId() {
      assertThat(cancel(ANIME, "abc", "{\"reason\": \"취소\"}"))
          .hasStatus(400)
          .bodyJson()
          .extractingPath("$.type")
          .isEqualTo("invalid-request");
    }

    /** 작품 개요의 대기 명령 카드도 등장인물 결정을 일반 취소 통로로 취소한다 — 그쪽 공백 검사가 못 거르는 공백 사유가 5xx로 새면 안 된다. */
    @Test
    @DisplayName("일반 취소 통로도 NBSP만 남은 사유를 400 invalid-request로 접는다")
    void generalCancelRejectsNonBreakingSpaceReason() {
      UUID commandId = pendingUnmerge();

      assertThat(
              mvc.post()
                  .uri("/v1/commands/%s/cancel".formatted(commandId))
                  .contentType(MediaType.APPLICATION_JSON)
                  .content("{\"reason\": \"\u00a0\"}")
                  .session(AdminSessionTestSupport.authenticatedSession(ACTOR, Instant.now()))
                  .exchange())
          .hasStatus(400)
          .bodyJson()
          .satisfies(
              body -> {
                assertThat(body).extractingPath("$.type").isEqualTo("invalid-request");
                assertThat(body)
                    .extractingPath("$.detail")
                    .isEqualTo("취소 사유가 비었다 — 등장인물 결정의 취소에는 사유가 필요하다");
              });
      assertThat(cancelStampOf(commandId)).containsEntry("canceled_by", null);
    }

    /** 묶기 한 건을 심고 풀기 결정을 대기로 둔다. */
    private UUID pendingUnmerge() {
      CharacterFixtures.merge(guideGen(), SATELLA, EMILIA, "reconcile_iso", false);
      return CharacterFixtures.enqueue(
          guideGen(),
          "entity_unmerge",
          "{\"entity_id\": \"%s\"}".formatted(SATELLA),
          null,
          "다른 사람",
          "admin-other");
    }
  }

  private MvcTestResult enqueue(String body) {
    return mvc.post()
        .uri("/v1/anime/%d/character-decisions".formatted(ANIME))
        .contentType(MediaType.APPLICATION_JSON)
        .content(body)
        .session(AdminSessionTestSupport.authenticatedSession(ACTOR, Instant.now()))
        .exchange();
  }

  private MvcTestResult cancel(long animeId, String commandId, String body) {
    var request =
        mvc.post()
            .uri("/v1/anime/%d/character-decisions/%s/cancel".formatted(animeId, commandId))
            .session(AdminSessionTestSupport.authenticatedSession(ACTOR, Instant.now()));
    if (body == null) {
      return request.exchange();
    }
    return request.contentType(MediaType.APPLICATION_JSON).content(body).exchange();
  }

  private static UUID commandIdOf(MvcTestResult result) {
    String body = new String(result.getResponse().getContentAsByteArray(), StandardCharsets.UTF_8);
    return UUID.fromString(JsonPath.read(body, "$.commandId"));
  }

  /** 적재된 명령 한 행 — 대상 키는 실린 쪽 칸만, 교정값은 정규화된 JSON 원문으로 읽는다. */
  private Map<String, Object> commandRow(UUID commandId) {
    return guideGen()
        .sql(
            """
            SELECT command_type, anime_id, reason, actor_name,
                   target_key->>'entity_id' AS entity_id,
                   target_key->>'cast_id' AS cast_id,
                   jsonb_typeof(target_key->'anime_id') AS anime_id_type,
                   correction->>'into' AS into,
                   correction::text AS correction,
                   prior::text AS prior
              FROM review_command WHERE command_id = :commandId
            """)
        .param("commandId", commandId)
        .query()
        .singleRow();
  }

  private Map<String, Object> cancelStampOf(UUID commandId) {
    return guideGen()
        .sql("SELECT cancel_reason, canceled_by FROM review_command WHERE command_id = :commandId")
        .param("commandId", commandId)
        .query()
        .singleRow();
  }

  private String mergedIntoOf(String entityId) {
    return guideGen()
        .sql("SELECT merged_into FROM entity WHERE entity_id = :entityId")
        .param("entityId", entityId)
        .query(String.class)
        .optional()
        .orElse(null);
  }

  private long commandCount() {
    return guideGen().sql("SELECT count(*) FROM review_command").query(Long.class).single();
  }

  private JdbcClient guideGen() {
    return JdbcClient.create(guideGenDataSource);
  }
}
