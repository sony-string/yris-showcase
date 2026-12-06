package com.yris.admin.character;

import static org.assertj.core.api.Assertions.assertThat;

import com.yris.admin.review.FactFixtures;
import com.yris.admin.testsupport.AdminSessionTestSupport;
import com.yris.admin.testsupport.PostgresSpringBootTest;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

/**
 * 인물 목록을 <strong>실제 계약 뷰 두 개</strong> 위에서 읽는다(SPEC-FDH-355-identity-api 케이스 1~5).
 *
 * <p>묶음의 대표는 뷰가 간선을 거슬러 올라가 정하고, 사실 수는 활성 판 포인터를 따라 센다 — 둘 다 뷰 안의 산식이라 가짜 행으로는 확인되지 않는다. 엔티티 매핑의
 * 식별자 가정(인물 뷰는 엔티티 하나 한 행, 출연 뷰는 작품·엔티티 참조 한 쌍 한 행)도 여기서 실제 행으로 본다.
 */
@PostgresSpringBootTest
@AutoConfigureMockMvc
@TestPropertySource(properties = "yris.asset.base-url=https://cdn.test")
class CharacterQueryIT {

  private static final long ANIME = 18L;
  private static final String EMILIA = "18:character:emilia";
  private static final String SATELLA = "18:character:satella";
  private static final String SILVER_HAIRED_GIRL = "18:character:iso:7f3a";
  private static final String PUCK = "18:character:puck";
  private static final String EMILIA_CAST = "88572";
  private static final String SATELLA_CAST = "88573";
  private static final String EMILIA_PORTRAIT = "characters/18/88572.webp";

  @Autowired private MockMvcTester mvc;

  @Autowired
  @Qualifier("guideGenDataSource")
  private DataSource guideGenDataSource;

  /**
   * 작품 18 — 임시 등록 인물이 satella에, satella가 emilia에 묶인 사슬 하나와 홀로 선 puck.
   *
   * <p>사실은 emilia 둘 · satella 하나라 무리 합이 셋이고 puck은 영이다.
   */
  @BeforeEach
  void seedAnime() {
    JdbcClient client = guideGen();
    for (String entityId : List.of(EMILIA, SATELLA, SILVER_HAIRED_GIRL, PUCK)) {
      CharacterFixtures.character(client, ANIME, entityId);
    }
    CharacterFixtures.merge(client, SATELLA, EMILIA, "admin", true);
    CharacterFixtures.merge(client, SILVER_HAIRED_GIRL, SATELLA, "reconcile_iso", false);
    CharacterFixtures.name(client, EMILIA, "Emilia", 1, true);
    CharacterFixtures.name(client, SATELLA, "Satella", 4, false);
    CharacterFixtures.name(client, SILVER_HAIRED_GIRL, "silver-haired girl", 1, false);
    CharacterFixtures.name(client, PUCK, "Puck", 1, true);
    FactFixtures.insertGlossary(client, ANIME, EMILIA, "Emilia", "에밀리아");
    FactFixtures.insertActiveFacts(
        client,
        ANIME,
        1,
        "timeline",
        List.of(
            FactFixtures.Fact.of(EMILIA, "{\"text\": \"왕선에 나선다\"}"),
            FactFixtures.Fact.of(EMILIA, "{\"text\": \"휘장을 잃는다\"}"),
            FactFixtures.Fact.of(SATELLA, "{\"text\": \"질투의 마녀\"}")));
    CharacterFixtures.cast(client, ANIME, "emilia", EMILIA_CAST, "Emilia");
    CharacterFixtures.cast(client, ANIME, "satella", SATELLA_CAST, "Satella");
    CharacterFixtures.portrait(client, ANIME, "emilia", EMILIA_CAST, EMILIA_PORTRAIT);
    CharacterFixtures.castGate(
        client,
        ANIME,
        EMILIA,
        null,
        null,
        "[\"%s\", \"%s\"]".formatted(EMILIA_CAST, SATELLA_CAST),
        true,
        EMILIA_CAST,
        2);
  }

  @AfterEach
  void clearFixtures() {
    CharacterFixtures.clear(guideGen());
  }

  /** 케이스 1 — 대표는 사슬 끝이고, 대표가 맨 앞 · 나머지는 식별자 오름차순이다. */
  @Test
  @DisplayName("묶인 엔티티는 대표 한 행으로 모이고 대표가 무리 맨 앞에 선다")
  void groupsMergedEntitiesUnderRoot() {
    assertThat(characters(ANIME))
        .hasStatusOk()
        .bodyJson()
        .satisfies(
            body -> {
              assertThat(body)
                  .extractingPath("$.characters[*].rootEntityId")
                  .asArray()
                  .as("무리 사실 수 셋인 emilia가 영인 puck보다 앞선다")
                  .containsExactly(EMILIA, PUCK);
              assertThat(body)
                  .extractingPath("$.characters[0].members[*].entityId")
                  .asArray()
                  .containsExactly(EMILIA, SILVER_HAIRED_GIRL, SATELLA);
              assertThat(body).extractingPath("$.characters[0].factCount").isEqualTo(3);
              assertThat(body).extractingPath("$.characters[0].displayKo").isEqualTo("에밀리아");
              assertThat(body).extractingPath("$.characters[0].confident").isEqualTo(true);
              assertThat(body)
                  .extractingPath("$.characters[0].members[2].mergeOrigin")
                  .isEqualTo("admin");
              assertThat(body)
                  .extractingPath("$.characters[0].members[2].mergeLocked")
                  .isEqualTo(true);
              assertThat(body)
                  .extractingPath("$.characters[0].members[2].names[0].surface")
                  .isEqualTo("Satella");
              assertThat(body)
                  .extractingPath("$.characters[0].members[2].names[0].revealEpisode")
                  .isEqualTo(4);
            });
  }

  /** 케이스 2 — 신호 열은 대표 행 것이다. 정합 의심 사유는 사유 이름 오름차순으로 온다. */
  @Test
  @DisplayName("대표 행의 신호와 짝 후보가 그대로 실린다")
  void carriesRootSignals() {
    JdbcClient client = guideGen();
    CharacterFixtures.suspicion(client, ANIME, EMILIA, "mask_link_candidate");
    CharacterFixtures.suspicion(client, ANIME, EMILIA, "ambiguous_merge");

    assertThat(characters(ANIME))
        .hasStatusOk()
        .bodyJson()
        .satisfies(
            body -> {
              assertThat(body)
                  .extractingPath("$.characters[0].signals.castUnmatched")
                  .isEqualTo(true);
              assertThat(body)
                  .extractingPath("$.characters[0].castCandidates")
                  .asArray()
                  .containsExactly(EMILIA_CAST, SATELLA_CAST);
              assertThat(body)
                  .extractingPath("$.characters[0].signals.suspicionReasons")
                  .asArray()
                  .containsExactly("ambiguous_merge", "mask_link_candidate");
              assertThat(body).extractingPath("$.characters[0].castMatch").isNull();
              assertThat(body).extractingPath("$.observedAt").isNotNull();
            });
  }

  /** 케이스 3 — 초상 결정은 그 초상이 붙는 인물 행과 출연 목록 행 양쪽에 보인다. */
  @Test
  @DisplayName("반영 대기 결정이 대상 인물 행에 붙고 초상 결정은 출연 목록 행에도 붙는다")
  void attachesPendingDecisions() {
    JdbcClient client = guideGen();
    UUID designate =
        CharacterFixtures.enqueue(
            client,
            "cast_designate",
            "{\"entity_id\": \"%s\"}".formatted(EMILIA),
            "{\"cast_id\": \"%s\"}".formatted(EMILIA_CAST),
            "본명 짝",
            "admin-other");
    FactFixtures.markDigestFailure(client, designate, "target_missing");
    CharacterFixtures.enqueue(
        client,
        "portrait_reveal",
        "{\"anime_id\": %d, \"cast_id\": \"%s\"}".formatted(ANIME, EMILIA_CAST),
        "{\"reveal_from\": 3}",
        "3화부터 얼굴",
        "admin-other");

    assertThat(characters(ANIME))
        .hasStatusOk()
        .bodyJson()
        .satisfies(
            body -> {
              assertThat(body)
                  .extractingPath("$.characters[0].pending[*].commandType")
                  .asArray()
                  .as("최근 적재순")
                  .containsExactly("portrait_reveal", "cast_designate");
              assertThat(body)
                  .extractingPath("$.characters[0].pending[1].targetEntityId")
                  .isEqualTo(EMILIA);
              assertThat(body)
                  .extractingPath("$.characters[0].pending[1].lastDigestFailure")
                  .as("소화 실패는 화면이 취소를 권하도록 그대로 실린다")
                  .isEqualTo("target_missing");
              assertThat(body)
                  .extractingPath("$.characters[0].pending[1].correction.cast_id")
                  .isEqualTo(EMILIA_CAST);
              assertThat(body)
                  .extractingPath("$.characters[0].pending[0].correction.reveal_from")
                  .isEqualTo(3);
              assertThat(body)
                  .extractingPath("$.characters[0].pending[0].actorName")
                  .isEqualTo("admin-other");
              assertThat(body)
                  .extractingPath(
                      "$.cast[?(@.castId == '%s')].pending[*].commandType".formatted(EMILIA_CAST))
                  .asArray()
                  .containsExactly("portrait_reveal");
              assertThat(body)
                  .extractingPath("$.characters[1].pending")
                  .asArray()
                  .as("다른 인물 행에는 붙지 않는다")
                  .isEmpty();
            });
  }

  /** 케이스 4 — 출연 목록이 없으면 지정 조작을 열 수 없다. 인물 행은 그대로 나온다. */
  @Test
  @DisplayName("출연 목록이 없는 작품은 castAvailable 거짓과 빈 출연 목록이다")
  void reportsMissingCast() {
    CharacterFixtures.character(guideGen(), 21L, "21:character:luffy");

    assertThat(characters(21L))
        .hasStatusOk()
        .bodyJson()
        .satisfies(
            body -> {
              assertThat(body).extractingPath("$.castAvailable").isEqualTo(false);
              assertThat(body).extractingPath("$.cast").asArray().isEmpty();
              assertThat(body)
                  .extractingPath("$.characters[*].rootEntityId")
                  .asArray()
                  .as("다른 작품의 인물이 섞이지 않는다")
                  .containsExactly("21:character:luffy");
              assertThat(body).extractingPath("$.observedAt").isNull();
            });
  }

  /** 케이스 5 — 사람이 정한 회차가 있으면 그 값이 계산값을 이긴다. */
  @Test
  @DisplayName("초상 주소는 절대 주소이고 사람이 정한 공개 회차가 계산값보다 앞선다")
  void resolvesPortrait() {
    CharacterFixtures.revealOverride(guideGen(), ANIME, EMILIA_CAST, 4);

    assertThat(characters(ANIME))
        .hasStatusOk()
        .bodyJson()
        .satisfies(
            body -> {
              assertThat(body)
                  .extractingPath("$.characters[0].portrait.url")
                  .isEqualTo("https://cdn.test/" + EMILIA_PORTRAIT);
              assertThat(body)
                  .extractingPath("$.characters[0].portrait.revealEpisode")
                  .isEqualTo(4);
              assertThat(body)
                  .extractingPath("$.characters[0].portrait.overridden")
                  .isEqualTo(true);
              assertThat(body)
                  .extractingPath("$.cast[?(@.castId == '%s')].portraitUrl".formatted(EMILIA_CAST))
                  .asArray()
                  .containsExactly("https://cdn.test/" + EMILIA_PORTRAIT);
              assertThat(body)
                  .extractingPath("$.cast[?(@.castId == '%s')].revealFrom".formatted(EMILIA_CAST))
                  .asArray()
                  .containsExactly(4);
              assertThat(body)
                  .extractingPath("$.cast[?(@.castId == '%s')].portraitUrl".formatted(SATELLA_CAST))
                  .asArray()
                  .as("초상 없는 출연 목록 행")
                  .containsExactly((Object) null);
            });
  }

  /**
   * 케이스 12(SPEC-FDH-355-split) — 규칙 한 행을 뷰가 양쪽 엔티티 행에 나눠 싣는다. 나뉜 구성원에는 기준 회차와 새 인물이, 새 인물 행에는 원래
   * 엔티티와 기준 회차가 선다.
   */
  @Test
  @DisplayName("나누기 규칙이 있으면 나뉜 구성원에 split, 새 인물 행에 splitSource가 실린다")
  void showsSplitRule() {
    JdbcClient client = guideGen();
    String satella14 = SATELLA + "~14";
    CharacterFixtures.character(client, ANIME, satella14);
    CharacterFixtures.split(client, ANIME, SATELLA, 14, satella14);

    assertThat(characters(ANIME))
        .hasStatusOk()
        .bodyJson()
        .satisfies(
            body -> {
              assertThat(body)
                  .extractingPath("$.characters[0].members[2].split")
                  .isEqualTo(Map.of("fromEpisode", 14, "intoEntityId", satella14));
              assertThat(body)
                  .extractingPath("$.characters[0].members[0].split")
                  .as("규칙 없는 구성원")
                  .isNull();
              assertThat(body).extractingPath("$.characters[0].splitSource").isNull();
              assertThat(body)
                  .extractingPath(
                      "$.characters[?(@.rootEntityId == '%s')].splitSource".formatted(satella14))
                  .asArray()
                  .containsExactly(Map.of("entityId", SATELLA, "fromEpisode", 14));
            });
  }

  /** 번호가 결측인 출연 목록 행은 번호 칸이 모두 같은 자리 값이다 — 식별자를 번호로 잡았다면 두 행이 한 엔티티로 접혀 같은 이름이 두 번 나온다. */
  @Test
  @DisplayName("번호가 결측인 출연 목록 행 둘이 접히지 않고 각자 나온다")
  void keepsCastRowsWithoutNumberApart() {
    JdbcClient client = guideGen();
    CharacterFixtures.cast(client, ANIME, "villager-a", "r0", "Villager A");
    CharacterFixtures.cast(client, ANIME, "villager-b", "r0", "Villager B");

    assertThat(characters(ANIME))
        .hasStatusOk()
        .bodyJson()
        .extractingPath("$.cast[?(@.castId == 'r0')].nameFull")
        .asArray()
        .containsExactlyInAnyOrder("Villager A", "Villager B");
  }

  private MvcTestResult characters(long animeId) {
    return mvc.get()
        .uri("/v1/anime/%d/characters".formatted(animeId))
        .session(
            AdminSessionTestSupport.authenticatedSession(
                AdminSessionTestSupport.ACCOUNT_ID, Instant.now()))
        .exchange();
  }

  private JdbcClient guideGen() {
    return JdbcClient.create(guideGenDataSource);
  }
}
