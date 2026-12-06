package com.yris.admin.review;

import static org.assertj.core.api.Assertions.assertThat;

import com.yris.admin.job.GuideGenJobFixtures;
import com.yris.admin.testsupport.AdminSessionTestSupport;
import com.yris.admin.testsupport.PostgresSpringBootTest;
import java.time.Instant;
import java.util.List;
import java.util.Map;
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
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.ObjectMapper;

/**
 * 명령 적재 3종 — <strong>실제 계약 함수 위에서</strong>.
 *
 * <p>어휘 위반의 판정 주체가 계약이라는 것이 이 슬라이스의 약속이다. 서버는 언어·블록 종류의 어휘를 들고 있지 않고, 계약의 거절 문면을 요청 위반으로 접는다 — 가짜를
 * 세우면 그 접힘이 검사되지 않는다.
 */
@PostgresSpringBootTest
@AutoConfigureMockMvc
class ReviewCommandIT {

  private static final long ANIME_ID = 21L;
  private static final String ACTOR = AdminSessionTestSupport.ACCOUNT_ID;
  private static final String VIEW_KEY = "21:3:ko:timeline";

  @Autowired private MockMvcTester mvc;

  @Autowired private ObjectMapper objectMapper;

  @Autowired
  @Qualifier("guideGenDataSource")
  private DataSource guideGenDataSource;

  @BeforeEach
  void insertTargetView() {
    ReviewFixtures.view(ANIME_ID, 3, "ko", "timeline").status("validated").insert(guideGen());
  }

  @AfterEach
  void clearFixtures() {
    ReviewFixtures.clear(guideGen());
    GuideGenJobFixtures.clear(guideGen());
    FactFixtures.clear(guideGen());
  }

  @Nested
  @DisplayName("적재")
  class Enqueue {

    /** 케이스 34 — 재생성은 지침을 싣고, 응답은 식별자 하나다. */
    @Test
    @DisplayName("재생성 명령은 200에 식별자를 싣고 지침·사유·적재자가 행에 남는다")
    void enqueuesRegeneration() {
      MvcTestResult result =
          enqueue(
              """
              {"commandType": "block_regen", "targetKey": {"viewKey": "21:3:ko:timeline"},
               "reason": "전투 카드가 비어 있음", "instruction": "  전투 축으로 다시 뽑을 것 "}
              """);

      assertThat(result).hasStatusOk();
      String commandId =
          (String) objectMapper.readValue(bodyOf(result), Map.class).get("commandId");
      Map<String, Object> row = commandRow(commandId);
      assertThat(row.get("command_type")).isEqualTo("block_regen");
      assertThat(row.get("instruction")).isEqualTo("전투 축으로 다시 뽑을 것");
      assertThat(row.get("reason")).isEqualTo("전투 카드가 비어 있음");
      assertThat(row.get("actor_name")).as("적재자는 세션에서 온다").isEqualTo(ACTOR);
      assertThat(row.get("correction")).isNull();
      assertThat(objectMapper.readTree((String) row.get("target_key")))
          .isEqualTo(
              objectMapper.readTree(
                  "{\"anime_id\": 21, \"boundary_n\": 3, \"lang\": \"ko\", \"block_type\": \"timeline\"}"));
    }

    /** 케이스 35 — 교정값은 키 표기만 접고 값은 그대로 계약에 실린다. */
    @Test
    @DisplayName("값 교정은 교정값 키를 계약 표기로 접어 싣고 값은 대조하지 않는다")
    void enqueuesCorrectionFolded() {
      MvcTestResult result =
          enqueue(
              """
              {"commandType": "delta_correct", "targetKey": {"viewKey": "21:3:ko:timeline"},
               "reason": "오기 교정",
               "correction": {"viewPath": "timeline.2", "correctedFields": {"title": "고친 제목", "whatever": 7}}}
              """);

      assertThat(result).hasStatusOk();
      String commandId =
          (String) objectMapper.readValue(bodyOf(result), Map.class).get("commandId");
      Map<String, Object> row = commandRow(commandId);
      assertThat(objectMapper.readTree((String) row.get("correction")))
          .isEqualTo(
              objectMapper.readTree(
                  "{\"view_path\": \"timeline.2\", \"corrected_fields\": {\"title\": \"고친 제목\", \"whatever\": 7}}"));
      assertThat(row.get("instruction")).isNull();
    }

    /** 케이스 36 — 재번역은 사유와 지침이 있어야 적재된다. 지침이 비면 400이다. */
    @Test
    @DisplayName("재번역은 사유와 지침으로 200이고 지침이 비면 400이다")
    void enqueuesRetranslation() {
      assertThat(
              enqueue(
                  """
                  {"commandType": "retranslate", "targetKey": {"viewKey": "21:3:ko:timeline"},
                   "reason": "어투 어색"}
                  """))
          .hasStatus(400)
          .bodyJson()
          .extractingPath("$.type")
          .isEqualTo("invalid-request");
      assertThat(commandCount()).isZero();

      assertThat(
              enqueue(
                  """
                  {"commandType": "retranslate", "targetKey": {"viewKey": "21:3:ko:timeline"},
                   "reason": "어투 어색", "instruction": "존댓말 대신 서술체로"}
                  """))
          .hasStatusOk()
          .bodyJson()
          .extractingPath("$.commandId")
          .isNotNull();
      assertThat(commandCount()).isEqualTo(1);
    }
  }

  @Nested
  @DisplayName("검증 표")
  class Validation {

    /** 케이스 37·38·39 — 유형·사유·필드 정합 위반은 요청 위반이고 아무것도 적재되지 않는다. */
    @Test
    @DisplayName("유형 밖·사유 누락·필드 부정합은 400 invalid-request다")
    void rejectsTableViolations() {
      assertRejected(
          """
          {"commandType": "soft_hide", "targetKey": {"viewKey": "21:3:ko:timeline"}, "reason": "x"}
          """);
      assertRejected(
          """
          {"commandType": "block_regen", "targetKey": {"viewKey": "21:3:ko:timeline"}}
          """);
      assertRejected(
          """
          {"commandType": "block_regen", "targetKey": {"viewKey": "21:3:ko:timeline"}, "reason": "   "}
          """);
      assertRejected(
          """
          {"commandType": "delta_correct", "targetKey": {"viewKey": "21:3:ko:timeline"}, "reason": "x"}
          """);
      assertRejected(
          """
          {"commandType": "block_regen", "targetKey": {"viewKey": "21:3:ko:timeline"}, "reason": "x",
           "correction": {"viewPath": "a", "correctedFields": {"b": 1}}}
          """);
      assertRejected(
          """
          {"commandType": "delta_correct", "targetKey": {"viewKey": "21:3:ko:timeline"}, "reason": "x",
           "instruction": "지침", "correction": {"viewPath": "a", "correctedFields": {"b": 1}}}
          """);
      assertThat(commandCount()).isZero();
    }

    /** 케이스 36b — 원어 뷰의 재번역은 소화기가 거부하므로 적재 전에 400이다. */
    @Test
    @DisplayName("원어(en) 뷰의 재번역은 400이고 아무것도 적재되지 않는다")
    void rejectsRetranslateOnSourceLanguageView() {
      assertThat(
              enqueue(
                  """
                  {"commandType": "retranslate", "targetKey": {"viewKey": "21:3:en:timeline"},
                   "reason": "x", "instruction": "서술체로"}
                  """))
          .hasStatus(400)
          .bodyJson()
          .extractingPath("$.type")
          .isEqualTo("invalid-request");
      assertThat(commandCount()).isZero();
    }

    /** 케이스 40c — 수집 블록(삽입곡 정리)의 값 교정은 적재 전에 400이다. */
    @Test
    @DisplayName("삽입곡 정리의 값 교정은 400이고 아무것도 적재되지 않는다")
    void rejectsCorrectionOnCollectedBlock() {
      assertThat(
              enqueue(
                  """
                  {"commandType": "delta_correct", "targetKey": {"viewKey": "21:3:ko:music-releases"},
                   "reason": "x", "correction": {"viewPath": "music.0", "correctedFields": {"title": "y"}}}
                  """))
          .hasStatus(400)
          .bodyJson()
          .extractingPath("$.type")
          .isEqualTo("invalid-request");
      assertThat(commandCount()).isZero();
    }

    /** 케이스 40 — 근원 교정 축은 와이어·계약 어느 표기로 와도 거절이다. */
    @Test
    @DisplayName("근원 교정 축은 양 표기 모두 400이다")
    void rejectsSourceAxisInEitherNotation() {
      for (String key :
          new String[] {"foldKey", "fold_key", "episodeOrdinal", "factPath", "remove"}) {
        assertThat(
                enqueue(
                    """
                    {"commandType": "delta_correct", "targetKey": {"viewKey": "21:3:ko:timeline"},
                     "reason": "x", "correction": {"viewPath": "a", "correctedFields": {"b": 1}, "%s": "v"}}
                    """
                        .formatted(key)))
            .as(key)
            .hasStatus(400)
            .bodyJson()
            .extractingPath("$.type")
            .isEqualTo("invalid-request");
      }
      assertThat(commandCount()).isZero();
    }

    /** 케이스 54 — 대상 뷰가 없으면 부재이고, 계약이 받아들인 적재도 되돌린다. */
    @Test
    @DisplayName("대상 뷰가 없으면 404이고 아무것도 적재되지 않는다")
    void rejectsMissingTarget() {
      assertThat(
              enqueue(
                  """
                  {"commandType": "block_regen", "targetKey": {"viewKey": "21:3:ko:clue-board"},
                   "reason": "x", "instruction": "지침"}
                  """))
          .hasStatus(404)
          .bodyJson()
          .extractingPath("$.type")
          .isEqualTo("not-found");
      assertThat(commandCount()).isZero();
    }

    /** 케이스 10·63 — 어휘 위반은 계약의 거절이 요청 위반으로 접힌다. 뷰 부재보다 앞선다. */
    @Test
    @DisplayName("언어·블록 종류 어휘 위반은 계약 거절이 400 invalid-request로 접힌다")
    void mapsVocabularyRejection() {
      assertThat(
              enqueue(
                  """
                  {"commandType": "block_regen", "targetKey": {"viewKey": "21:3:KO:timeline"},
                   "reason": "x"}
                  """))
          .hasStatus(400)
          .bodyJson()
          .extractingPath("$.type")
          .isEqualTo("invalid-request");
      assertThat(
              enqueue(
                  """
                  {"commandType": "block_regen", "targetKey": {"viewKey": "21:3:ko:foo-bar"},
                   "reason": "x"}
                  """))
          .hasStatus(400)
          .bodyJson()
          .extractingPath("$.type")
          .isEqualTo("invalid-request");
      assertThat(commandCount()).isZero();
    }

    @Test
    @DisplayName("뷰 키 형식 위반은 400 invalid-query다")
    void rejectsMalformedViewKey() {
      assertThat(
              enqueue(
                  """
                  {"commandType": "block_regen", "targetKey": {"viewKey": "21:ko"}, "reason": "x"}
                  """))
          .hasStatus(400)
          .bodyJson()
          .extractingPath("$.type")
          .isEqualTo("invalid-query");
    }
  }

  @Nested
  @DisplayName("근원 방식")
  class SourceModes {

    private static final String SOURCE_VIEW_KEY = "21:3:en:ability-table";

    @BeforeEach
    void insertSourceView() {
      ReviewFixtures.view(ANIME_ID, 3, "en", "ability-table")
          .status("validated")
          .payload(
              """
              {"abilities": [{"name": "Zoltraak", "description": "kill"},
                             {"name": "Flight", "description": "fly"},
                             {"name": "Spell Collecting", "description": "hobby"}]}
              """)
          .cardTargets(
              """
              [{"view_path": "abilities.0", "fold_key": "zoltraak", "fact_path": "",
                "episode_ordinal": 1, "editable_fields": ["name", "description"]},
               {"view_path": "abilities.1", "fold_key": "flight", "fact_path": "abilities.0",
                "episode_ordinal": 2, "editable_fields": ["name", "description"]},
               {"view_path": "abilities.2", "fold_key": "spell-collecting", "fact_path": "abilities.1",
                "episode_ordinal": 3, "editable_fields": ["name", "description"]},
               {"view_path": "abilities.2.sub.0", "fold_key": "spell-collecting", "fact_path": "abilities.1.sub.0",
                "episode_ordinal": 3, "editable_fields": []},
               {"view_path": "abilities.3", "fold_key": "battle#2", "fact_path": "",
                "episode_ordinal": 3, "editable_fields": ["name"]}]
              """)
          .insert(guideGen());
      // 출처는 곁표에 산다 — abilities.1은 출처가 아직 없는 카드로 둔다.
      ReviewFixtures.insertCardSource(
          guideGen(),
          ANIME_ID,
          3,
          "en",
          "ability-table",
          "abilities.0",
          "zoltraak",
          "",
          1,
          """
          [{"fold_key": "zoltraak", "episode_ordinal": 1, "fact_path": "",
            "fields": {"name": "Zoltraak", "description": "kill"}}]
          """);
      ReviewFixtures.insertCardSource(
          guideGen(),
          ANIME_ID,
          3,
          "en",
          "ability-table",
          "abilities.2",
          "spell-collecting",
          "abilities.1",
          3,
          """
          [{"fold_key": "spell-collecting", "episode_ordinal": 3, "fact_path": "abilities.1",
            "fields": {"name": "Spell Collecting", "description": "hobby"}}]
          """);
      // 카드 출처가 가리키는 지금 활성 사실 — 원천 사실 고치기는 그 원소의 항목 지문을 싣는다.
      FactFixtures.insertActiveFact(
          guideGen(),
          ANIME_ID,
          3,
          "ability-table",
          "spell-collecting",
          """
          {"abilities": [{"name": "Grimoire", "description": "book"},
                         {"name": "Spell Collecting", "description": "hobby"}]}
          """);
    }

    /** 근원 축은 화면이 아니라 카드 출처가 채운다 — 화면과 같은 활성 판이라 지목한 카드와 고치는 사실이 짝이다. */
    @Test
    @DisplayName("원천 사실 고치기는 카드 출처의 접기 키·사실 경로·회차를 싣고 사유 앞에 요약을 붙인다")
    void enqueuesSourceCorrection() {
      MvcTestResult result =
          enqueue(
              """
              {"commandType": "delta_correct", "targetKey": {"viewKey": "21:3:en:ability-table"},
               "reason": "철자 오기",
               "correction": {"mode": "source", "viewPath": "abilities.2",
                              "correctedFields": {"name": "Spell Collection"}}}
              """);

      assertThat(result).hasStatusOk();
      Map<String, Object> row =
          commandRow((String) objectMapper.readValue(bodyOf(result), Map.class).get("commandId"));
      assertThat(objectMapper.readTree((String) row.get("correction")))
          .isEqualTo(
              objectMapper.readTree(
                  """
                  {"fold_key": "spell-collecting", "corrected_fields": {"name": "Spell Collection"},
                   "fact_path": "abilities.1", "item_digest": "%s", "episode_ordinal": 3}
                  """
                      .formatted(spellCollectingDigest())));
      assertThat(objectMapper.readTree((String) row.get("target_key")))
          .isEqualTo(
              objectMapper.readTree(
                  "{\"anime_id\": 21, \"boundary_n\": 3, \"lang\": \"en\", \"block_type\": \"ability-table\"}"));
      assertThat(row.get("reason"))
          .isEqualTo(
              "[원천 사실 고치기] 뷰 21:3:en:ability-table · 카드 abilities.2 · 사실 spell-collecting · 3화 사실"
                  + " · name: \"Spell Collecting\" → \"Spell Collection\" | 사유: 철자 오기");
    }

    /** 사실 최상위를 덮는 카드는 사실 경로를 싣지 않는다 — 소화기의 생략 의미와 같다. */
    @Test
    @DisplayName("빈 사실 경로는 싣지 않는다")
    void omitsEmptyFactPath() {
      MvcTestResult result =
          enqueue(
              """
              {"commandType": "delta_correct", "targetKey": {"viewKey": "21:3:en:ability-table"},
               "reason": "x",
               "correction": {"mode": "source", "viewPath": "abilities.0",
                              "correctedFields": {"description": "kills"}}}
              """);

      assertThat(result).hasStatusOk();
      Map<String, Object> row =
          commandRow((String) objectMapper.readValue(bodyOf(result), Map.class).get("commandId"));
      assertThat(objectMapper.readTree((String) row.get("correction")))
          .isEqualTo(
              objectMapper.readTree(
                  """
                  {"fold_key": "zoltraak", "corrected_fields": {"description": "kills"},
                   "episode_ordinal": 1}
                  """));
    }

    @Test
    @DisplayName("카드의 고칠 필드 밖·없는 카드 경로·한글 새 값은 400이고 아무것도 적재되지 않는다")
    void rejectsSourceCorrectionOutsideCard() {
      assertRejected(
          """
          {"commandType": "delta_correct", "targetKey": {"viewKey": "21:3:en:ability-table"},
           "reason": "x",
           "correction": {"mode": "source", "viewPath": "abilities.2", "correctedFields": {"color": "red"}}}
          """);
      assertRejected(
          """
          {"commandType": "delta_correct", "targetKey": {"viewKey": "21:3:en:ability-table"},
           "reason": "x",
           "correction": {"mode": "source", "viewPath": "abilities.9", "correctedFields": {"name": "y"}}}
          """);
      assertRejected(
          """
          {"commandType": "delta_correct", "targetKey": {"viewKey": "21:3:en:ability-table"},
           "reason": "x",
           "correction": {"mode": "source", "viewPath": "abilities.2", "correctedFields": {"name": "마법 수집"}}}
          """);
      assertThat(commandCount()).isZero();
    }

    /** 한국어 화면에서 지적하고 영어 원문을 고쳐 넣는다 — 계약 대상은 원어 뷰, 요약의 현재 값은 원어 카드 값이다. */
    @Test
    @DisplayName("한국어 뷰의 원천 사실 고치기는 원어 대상 키로 적재되고 요약에 지적 언어와 원어 현재 값이 선다")
    void enqueuesSourceCorrectionFromTranslatedView() {
      insertTranslatedView();

      MvcTestResult result =
          enqueue(
              """
              {"commandType": "delta_correct", "targetKey": {"viewKey": "21:3:ko:ability-table"},
               "reason": "능력이 아님",
               "correction": {"mode": "source", "viewPath": "abilities.2",
                              "correctedFields": {"name": "Spell Collection"}}}
              """);

      assertThat(result).hasStatusOk();
      Map<String, Object> row =
          commandRow((String) objectMapper.readValue(bodyOf(result), Map.class).get("commandId"));
      assertThat(objectMapper.readTree((String) row.get("target_key")))
          .isEqualTo(
              objectMapper.readTree(
                  "{\"anime_id\": 21, \"boundary_n\": 3, \"lang\": \"en\", \"block_type\": \"ability-table\"}"));
      assertThat(objectMapper.readTree((String) row.get("correction")))
          .isEqualTo(
              objectMapper.readTree(
                  """
                  {"fold_key": "spell-collecting", "corrected_fields": {"name": "Spell Collection"},
                   "fact_path": "abilities.1", "item_digest": "%s", "episode_ordinal": 3}
                  """
                      .formatted(spellCollectingDigest())));
      assertThat(row.get("reason"))
          .isEqualTo(
              "[원천 사실 고치기 · 한국어 뷰에서 지적] 뷰 21:3:ko:ability-table · 카드 abilities.2"
                  + " · 사실 spell-collecting · 3화 사실 · name: \"Spell Collecting\" → \"Spell Collection\""
                  + " | 사유: 능력이 아님");
    }

    @Test
    @DisplayName("한국어 뷰의 카드 삭제는 원어·진행 회차 대상 키로 적재된다")
    void enqueuesRemovalFromTranslatedView() {
      insertTranslatedView();
      GuideGenJobFixtures.insertSucceededJob(guideGen(), ANIME_ID, 12);

      MvcTestResult result =
          enqueue(
              """
              {"commandType": "delta_correct", "targetKey": {"viewKey": "21:3:ko:ability-table"},
               "reason": "x", "correction": {"mode": "remove", "viewPath": "abilities.2"}}
              """);

      assertThat(result).hasStatusOk();
      Map<String, Object> row =
          commandRow((String) objectMapper.readValue(bodyOf(result), Map.class).get("commandId"));
      assertThat(objectMapper.readTree((String) row.get("target_key")))
          .isEqualTo(
              objectMapper.readTree(
                  "{\"anime_id\": 21, \"boundary_n\": 12, \"lang\": \"en\", \"block_type\": \"ability-table\"}"));
      assertThat((String) row.get("reason")).startsWith("[카드 삭제 · 한국어 뷰에서 지적] ");
    }

    /**
     * 근원 교정은 그 사실을 실은 경계·두 언어 뷰를 다시 만든다 — 그 뷰들의 명령 목록·미소화 명령 수(승인 자격)에 함께 잡힌다. 3화 사실의 명령이 경계 3·5·7
     * 뷰에 걸리고(경계 5·7 뷰는 같은 키의 4화 사실을 싣는다), 그 사실을 싣지 않은 뷰는 잡히지 않는다. 명령 회차보다 앞 경계의 뷰는 별도 클래스가 본다.
     */
    @Test
    @DisplayName("근원 교정 명령은 그 접기 키를 카드 대응에 실은 모든 뷰의 미소화 명령이다")
    void sourceCommandAppearsOnEveryViewCarryingTheFact() {
      insertTranslatedView();
      ReviewFixtures.view(ANIME_ID, 5, "en", "ability-table")
          .status("validated")
          .cardTargets(
              """
              [{"view_path": "abilities.4", "fold_key": "spell-collecting", "fact_path": "abilities.1",
                "episode_ordinal": 4, "editable_fields": ["name"]}]
              """)
          .insert(guideGen());
      ReviewFixtures.view(ANIME_ID, 5, "ko", "ability-table")
          .status("validated")
          .cardTargets(
              """
              [{"view_path": "abilities.0", "fold_key": "zoltraak", "fact_path": "",
                "episode_ordinal": 1, "editable_fields": ["name"]}]
              """)
          .insert(guideGen());
      // 카드의 대표 키는 다르지만 출처에 그 저장 키의 사실이 든 뷰 — 이 뷰도 다시 만들어진다.
      ReviewFixtures.view(ANIME_ID, 7, "en", "ability-table")
          .status("validated")
          .cardTargets(
              """
              [{"view_path": "abilities.0", "fold_key": "collector", "fact_path": "abilities.0",
                "episode_ordinal": 7, "editable_fields": ["name"]}]
              """)
          .insert(guideGen());
      ReviewFixtures.insertCardSource(
          guideGen(),
          ANIME_ID,
          7,
          "en",
          "ability-table",
          "abilities.0",
          "collector",
          "abilities.0",
          7,
          """
          [{"fold_key": "spell-collecting", "episode_ordinal": 4, "fact_path": "abilities.1",
            "fields": {"name": "Spell Collecting"}},
           {"fold_key": "collector", "episode_ordinal": 7, "fact_path": "abilities.0",
            "fields": {"description": "collects"}}]
          """);

      assertThat(
              enqueue(
                  """
                  {"commandType": "delta_correct", "targetKey": {"viewKey": "21:3:ko:ability-table"},
                   "reason": "x", "correction": {"mode": "source", "viewPath": "abilities.2",
                                                "correctedFields": {"name": "Spell Collection"}}}
                  """))
          .hasStatusOk();

      for (String viewKey :
          new String[] {
            "21:3:ko:ability-table",
            "21:3:en:ability-table",
            "21:5:en:ability-table",
            "21:7:en:ability-table"
          }) {
        assertThat(pendingCommandsOf(viewKey))
            .bodyJson()
            .extractingPath("$.items.length()")
            .as(viewKey)
            .isEqualTo(1);
        assertThat(get("/v1/views/" + viewKey))
            .bodyJson()
            .extractingPath("$.pendingCommandCount")
            .as(viewKey)
            .isEqualTo(1);
      }
      assertThat(pendingCommandsOf("21:5:ko:ability-table"))
          .bodyJson()
          .extractingPath("$.items.length()")
          .as("그 사실을 싣지 않은 뷰")
          .isEqualTo(0);
      assertThat(get("/v1/anime/21/views?boundary=5&lang=en"))
          .bodyJson()
          .extractingPath("$.items[?(@.blockType == 'ability-table')].isBatchApprovable")
          .as("다른 경계 뷰도 일괄 승인에서 빠진다")
          .isEqualTo(List.of(false));
    }

    private String spellCollectingDigest() {
      return FactFixtures.itemDigest(
          guideGen(), ANIME_ID, 3, "ability-table", "spell-collecting", "abilities.1");
    }

    /** 원어 뷰와 같은 사실·같은 카드 대응을 싣는 한국어 뷰 — 본문은 번역이다. */
    private void insertTranslatedView() {
      ReviewFixtures.view(ANIME_ID, 3, "ko", "ability-table")
          .status("validated")
          .payload(
              """
              {"abilities": [{"name": "졸트라크", "description": "살상"},
                             {"name": "비행", "description": "날기"},
                             {"name": "마법 수집", "description": "취미"}]}
              """)
          .cardTargets(
              """
              [{"view_path": "abilities.2", "fold_key": "spell-collecting", "fact_path": "abilities.1",
                "episode_ordinal": 3, "editable_fields": ["name", "description"]}]
              """)
          .insert(guideGen());
      // 출처는 판에 묶인다 — 한국어 뷰는 한국어 판 행을 따로 갖는다(값은 원어 사실 그대로).
      ReviewFixtures.insertCardSource(
          guideGen(),
          ANIME_ID,
          3,
          "ko",
          "ability-table",
          "abilities.2",
          "spell-collecting",
          "abilities.1",
          3,
          """
          [{"fold_key": "spell-collecting", "episode_ordinal": 3, "fact_path": "abilities.1",
            "fields": {"name": "Spell Collecting", "description": "hobby"}}]
          """);
    }

    /**
     * 합쳐진 카드 — 4화 사실과 9화 증분 사실이 한 카드로 접혔고, 9화 사실은 다른 저장 키다. 화면은 순번만 보내고 접기 키·회차·사실 경로는 고른 원소가 준다.
     */
    @Test
    @DisplayName("합쳐진 카드는 고른 회차 사실의 접기 키·회차·사실 경로를 싣고 순번 규칙을 지킨다")
    void enqueuesChosenEpisodeFact() {
      ReviewFixtures.view(ANIME_ID, 9, "en", "ability-table")
          .status("validated")
          .cardTargets(
              """
              [{"view_path": "abilities.0", "fold_key": "spell-collecting", "fact_path": "abilities.0",
                "episode_ordinal": 9, "editable_fields": ["name", "description"]}]
              """)
          .insert(guideGen());
      ReviewFixtures.insertCardSource(
          guideGen(),
          ANIME_ID,
          9,
          "en",
          "ability-table",
          "abilities.0",
          "spell-collecting",
          "abilities.0",
          9,
          """
          [{"fold_key": "spell-collecting", "episode_ordinal": 4, "fact_path": "abilities.1",
            "fields": {"name": "Spell Collecting", "description": "hobby"}},
           {"fold_key": "spell-collecting-alt", "episode_ordinal": 9, "fact_path": "abilities.0",
            "fields": {"description": "a lifelong hobby"}}]
          """);
      FactFixtures.insertActiveFact(
          guideGen(),
          ANIME_ID,
          9,
          "ability-table",
          "spell-collecting-alt",
          "{\"abilities\": [{\"name\": \"Spell Collecting\", \"description\": \"a lifelong hobby\"}]}");

      assertRejected(
          """
          {"commandType": "delta_correct", "targetKey": {"viewKey": "21:9:en:ability-table"},
           "reason": "x", "correction": {"mode": "source", "viewPath": "abilities.0",
                                        "correctedFields": {"description": "y"}}}
          """);
      assertRejected(
          """
          {"commandType": "delta_correct", "targetKey": {"viewKey": "21:9:en:ability-table"},
           "reason": "x", "correction": {"mode": "source", "viewPath": "abilities.0", "sourceIndex": 1,
                                        "correctedFields": {"name": "y"}}}
          """);
      assertRejected(
          """
          {"commandType": "delta_correct", "targetKey": {"viewKey": "21:9:en:ability-table"},
           "reason": "x", "correction": {"mode": "source", "viewPath": "abilities.0", "sourceIndex": 2,
                                        "correctedFields": {"description": "y"}}}
          """);
      assertThat(commandCount()).isZero();

      MvcTestResult result =
          enqueue(
              """
              {"commandType": "delta_correct", "targetKey": {"viewKey": "21:9:en:ability-table"},
               "reason": "취미가 아님",
               "correction": {"mode": "source", "viewPath": "abilities.0", "sourceIndex": 1,
                              "correctedFields": {"description": "a study habit"}}}
              """);

      assertThat(result).hasStatusOk();
      Map<String, Object> row =
          commandRow((String) objectMapper.readValue(bodyOf(result), Map.class).get("commandId"));
      assertThat(objectMapper.readTree((String) row.get("correction")))
          .isEqualTo(
              objectMapper.readTree(
                  """
                  {"fold_key": "spell-collecting-alt", "corrected_fields": {"description": "a study habit"},
                   "fact_path": "abilities.0", "item_digest": "%s", "episode_ordinal": 9}
                  """
                      .formatted(
                          FactFixtures.itemDigest(
                              guideGen(),
                              ANIME_ID,
                              9,
                              "ability-table",
                              "spell-collecting-alt",
                              "abilities.0"))));
      assertThat(row.get("reason"))
          .isEqualTo(
              "[원천 사실 고치기] 뷰 21:9:en:ability-table · 카드 abilities.0"
                  + " · 사실 spell-collecting-alt · 9화 사실"
                  + " · description: \"a lifelong hobby\" → \"a study habit\" | 사유: 취미가 아님");
    }

    /** 출처가 없으면 카드가 몇 회차 사실을 합친 것인지 알 수 없다 — 다음 잡이 출처를 채울 때까지 닫는다. */
    @Test
    @DisplayName("출처가 없는 카드의 원천 사실 고치기는 400이고 상세에서도 닫혀 있다")
    void rejectsSourceCorrectionWithoutSources() {
      assertRejected(
          """
          {"commandType": "delta_correct", "targetKey": {"viewKey": "21:3:en:ability-table"},
           "reason": "x", "correction": {"mode": "source", "viewPath": "abilities.1",
                                        "correctedFields": {"name": "Flying"}}}
          """);
      assertThat(get("/v1/views/21:3:en:ability-table"))
          .bodyJson()
          .extractingPath("$.cardTargets[?(@.viewPath == 'abilities.1')].sourceEditable")
          .isEqualTo(List.of(false));
    }

    @Test
    @DisplayName("근원 방식의 대상 뷰가 없으면 404다")
    void rejectsMissingSourceView() {
      assertThat(
              enqueue(
                  """
                  {"commandType": "delta_correct", "targetKey": {"viewKey": "21:9:en:ability-table"},
                   "reason": "x", "correction": {"mode": "remove", "viewPath": "abilities.0"}}
                  """))
          .hasStatus(404);
    }

    /** 삭제는 경계 이하 체인에만 적용된다 — 뷰 경계로 넣으면 뒤 회차에서 같은 키로 다시 쓰인 사실이 남는다. */
    @Test
    @DisplayName("카드 삭제는 접기 키와 remove만 싣고 대상 경계를 작품 진행 회차로 둔다")
    void enqueuesRemovalAtProgressedBoundary() {
      GuideGenJobFixtures.insertSucceededJob(guideGen(), ANIME_ID, 12);

      MvcTestResult result =
          enqueue(
              """
              {"commandType": "delta_correct", "targetKey": {"viewKey": "21:3:en:ability-table"},
               "reason": "마법 수집은 능력이 아님",
               "correction": {"mode": "remove", "viewPath": "abilities.2"}}
              """);

      assertThat(result).hasStatusOk();
      Map<String, Object> row =
          commandRow((String) objectMapper.readValue(bodyOf(result), Map.class).get("commandId"));
      assertThat(objectMapper.readTree((String) row.get("correction")))
          .isEqualTo(
              objectMapper.readTree("{\"fold_key\": \"spell-collecting\", \"remove\": true}"));
      assertThat(objectMapper.readTree((String) row.get("target_key")))
          .isEqualTo(
              objectMapper.readTree(
                  "{\"anime_id\": 21, \"boundary_n\": 12, \"lang\": \"en\", \"block_type\": \"ability-table\"}"));
      assertThat(row.get("reason"))
          .isEqualTo(
              "[카드 삭제] 뷰 21:3:en:ability-table · 카드 abilities.2 · 사실 spell-collecting(3화)"
                  + " · 대상 경계 12화까지 · 이 뷰에서 함께 사라지는 카드 2장 | 사유: 마법 수집은 능력이 아님");
      assertThat(
              mvc.get()
                  .uri("/v1/anime/{animeId}/pending-commands", ANIME_ID)
                  .session(session())
                  .exchange())
          .bodyJson()
          .extractingPath("$.items[0].targetLabel")
          .as("미소화 명령 목록이 방식을 가른다")
          .isEqualTo("12화 · EN · 능력 정리 · spell-collecting · 카드 삭제");
    }

    @Test
    @DisplayName("성공한 잡 이력이 없으면 카드 삭제의 대상 경계는 보고 있는 뷰의 경계다")
    void removalFallsBackToViewBoundary() {
      MvcTestResult result =
          enqueue(
              """
              {"commandType": "delta_correct", "targetKey": {"viewKey": "21:3:en:ability-table"},
               "reason": "x", "correction": {"mode": "remove", "viewPath": "abilities.1"}}
              """);

      assertThat(result).hasStatusOk();
      Map<String, Object> row =
          commandRow((String) objectMapper.readValue(bodyOf(result), Map.class).get("commandId"));
      assertThat(objectMapper.readTree((String) row.get("target_key")).get("boundary_n").asInt())
          .isEqualTo(3);
    }

    /** 삭제 단위는 원 키 전량이라 같은 원 키의 다른 교전까지 지워진다 — 소화기와 같은 선이다. */
    @Test
    @DisplayName("재개전 카드의 삭제는 400이다")
    void rejectsRemovalOfReopenedCard() {
      assertRejected(
          """
          {"commandType": "delta_correct", "targetKey": {"viewKey": "21:3:en:ability-table"},
           "reason": "x", "correction": {"mode": "remove", "viewPath": "abilities.3"}}
          """);
      assertThat(commandCount()).isZero();
    }

    @Test
    @DisplayName("뷰 직접 교정도 사유 앞에 방식·뷰·카드·바뀌는 값 요약이 붙는다")
    void prefixesViewCorrectionSummary() {
      MvcTestResult result =
          enqueue(
              """
              {"commandType": "delta_correct", "targetKey": {"viewKey": "21:3:en:ability-table"},
               "reason": "표현 다듬기",
               "correction": {"viewPath": "abilities.1", "correctedFields": {"description": "flies"}}}
              """);

      assertThat(result).hasStatusOk();
      Map<String, Object> row =
          commandRow((String) objectMapper.readValue(bodyOf(result), Map.class).get("commandId"));
      assertThat(row.get("reason"))
          .isEqualTo(
              "[이 뷰만 고치기] 뷰 21:3:en:ability-table · 카드 abilities.1"
                  + " · description: \"fly\" → \"flies\" | 사유: 표현 다듬기");
    }
  }

  private void assertRejected(String body) {
    assertThat(enqueue(body))
        .hasStatus(400)
        .bodyJson()
        .extractingPath("$.type")
        .isEqualTo("invalid-request");
  }

  private MvcTestResult get(String uri) {
    return mvc.get().uri(uri).session(session()).exchange();
  }

  private MvcTestResult pendingCommandsOf(String viewKey) {
    return mvc.get()
        .uri("/v1/anime/{animeId}/pending-commands?viewKey={viewKey}", ANIME_ID, viewKey)
        .session(session())
        .exchange();
  }

  private MvcTestResult enqueue(String body) {
    return mvc.post()
        .uri("/v1/commands")
        .contentType(MediaType.APPLICATION_JSON)
        .content(body)
        .session(session())
        .exchange();
  }

  private static String bodyOf(MvcTestResult result) {
    return new String(
        result.getResponse().getContentAsByteArray(), java.nio.charset.StandardCharsets.UTF_8);
  }

  private Map<String, Object> commandRow(String commandId) {
    return guideGen()
        .sql(
            """
            SELECT command_type, target_key::text AS target_key, correction::text AS correction,
                   reason, instruction, actor_name
              FROM review_command WHERE command_id = CAST(:commandId AS uuid)
            """)
        .param("commandId", commandId)
        .query()
        .singleRow();
  }

  private long commandCount() {
    return guideGen().sql("SELECT count(*) FROM review_command").query(Long.class).single();
  }

  private static MockHttpSession session() {
    return AdminSessionTestSupport.authenticatedSession(ACTOR, Instant.now());
  }

  private JdbcClient guideGen() {
    return JdbcClient.create(guideGenDataSource);
  }
}
