package com.yris.admin.review;

import static org.assertj.core.api.Assertions.assertThat;

import com.yris.admin.testsupport.AdminSessionTestSupport;
import com.yris.admin.testsupport.PostgresSpringBootTest;
import java.time.Instant;
import java.util.List;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

/**
 * 원천 사실 명령의 승인 차단은 그 사실이 실리는 경계로 한정된다 — 목록 배지·상세 대기 수·대상 뷰 좁히기·승인 사전 판정이 같은 조각을 쓰는가.
 *
 * <p>경계 5·9 뷰가 둘 다 같은 접기 키를 싣는다(경계 5는 3화 사실, 경계 9는 7화 사실). 7화 명령은 경계 9만 막아야 하고, 회차를 모르는 명령은 모든 경계를
 * 막아야 한다. 네 표면 중 하나만 조각을 빠뜨리면 «배지는 0인데 승인은 409»가 된다.
 */
@PostgresSpringBootTest
@AutoConfigureMockMvc
class SourceCommandBoundaryIT {

  private static final long ANIME_ID = 36L;
  private static final String BLOCK = "timeline";
  private static final String KEY = "36:timeline:siege";

  @Autowired private MockMvcTester mvc;

  @Autowired
  @Qualifier("guideGenDataSource")
  private DataSource guideGenDataSource;

  @BeforeEach
  void insertViews() {
    for (String lang : List.of("en", "ko")) {
      view(5, lang, 3);
      view(9, lang, 7);
    }
  }

  @AfterEach
  void clearFixtures() {
    ReviewFixtures.clear(guideGen());
    FactFixtures.clear(guideGen());
  }

  /** 케이스 31. */
  @Test
  @DisplayName("7화 원천 명령은 경계 9 뷰만 막고, 같은 키의 앞 회차 사실을 실은 경계 5 뷰는 막지 않는다")
  void blocksOnlyBoundariesCarryingTheEpisode() {
    FactFixtures.enqueue(
        guideGen(),
        FactFixtures.targetKey(ANIME_ID, 7, BLOCK),
        "{\"fold_key\": \"%s\", \"episode_ordinal\": 7, \"remove\": true}".formatted(KEY),
        "admin-other");

    for (String lang : List.of("en", "ko")) {
      assertSurfaces(5, lang, 0);
      assertSurfaces(9, lang, 1);
    }
    assertThat(promote(List.of(viewKey(5, "en")))).hasStatusOk();
    assertThat(promote(List.of(viewKey(5, "ko")))).hasStatusOk();
    assertThat(promote(List.of(viewKey(9, "en"), viewKey(9, "ko"))))
        .hasStatus(409)
        .bodyJson()
        .isLenientlyEqualTo(
            """
            {"type": "transition-conflict",
             "conflicts": [{"viewKey": "36:9:en:timeline", "condition": "pending-commands"},
                           {"viewKey": "36:9:ko:timeline", "condition": "pending-commands"}]}
            """);
  }

  /** 케이스 32 — 대상 전체 삭제는 회차가 없어 닿는 회차를 모른다. */
  @Test
  @DisplayName("회차 없는 대상 전체 삭제 대기는 모든 경계를 막는다")
  void subjectRemovalBlocksEveryBoundary() {
    FactFixtures.enqueue(
        guideGen(),
        FactFixtures.targetKey(ANIME_ID, 9, BLOCK),
        "{\"fold_key\": \"%s\", \"remove\": true}".formatted(KEY),
        "admin-other");

    for (String lang : List.of("en", "ko")) {
      assertSurfaces(5, lang, 1);
      assertSurfaces(9, lang, 1);
    }
    assertThat(promote(List.of(viewKey(5, "en")))).hasStatus(409);
  }

  /** 케이스 33 — 적재 함수가 받지 않는 옛 모양을 원시 삽입으로 만든다. */
  @Test
  @DisplayName("회차 자리에 숫자가 아닌 값이 든 명령도 모든 경계를 막고 조회는 깨지지 않는다")
  void malformedEpisodeBlocksWithoutBreakingQueries() {
    FactFixtures.insertRawCommand(
        guideGen(),
        ANIME_ID,
        FactFixtures.targetKey(ANIME_ID, 7, BLOCK),
        "{\"fold_key\": \"%s\", \"episode_ordinal\": \"x\", \"corrected_fields\": {\"title\": \"T\"}}"
            .formatted(KEY));

    for (String lang : List.of("en", "ko")) {
      assertSurfaces(5, lang, 1);
      assertSurfaces(9, lang, 1);
    }
  }

  /** 케이스 34 — 다시 만들어질 예정 기록은 표시일 뿐 승인 재료가 아니다. */
  @Test
  @DisplayName("다시 만들어질 예정 기록만 있고 명령이 없으면 일괄 승인 대상이고 승인도 200이다")
  void rebuildPendingDoesNotBlockApproval() {
    FactFixtures.insertRebuildPending(guideGen(), ANIME_ID, 5, "en", BLOCK);

    assertSurfaces(5, "en", 0);
    assertThat(promote(List.of(viewKey(5, "en")))).hasStatusOk();
  }

  /** 다시 맞붙은 교전 카드는 카드·출처 모두 접미 키를 싣고, 사실 목록의 원천 사실 명령은 저장 키(원 키)를 싣는다. */
  @Test
  @DisplayName("다시 맞붙은 교전 카드를 실은 뷰도 원 키의 원천 사실 명령에 막힌다 — 카드 키로 실리든 출처 키로 실리든")
  void reengagementCardsAreBlockedByTheBaseKey() {
    String battle = "battle-record";
    ReviewFixtures.view(ANIME_ID, 9, "en", battle)
        .status("validated")
        .cardTargets(
            """
            [{"view_path": "battle.1", "fold_key": "36:battle:raid#2", "fact_path": "battle.0",
              "episode_ordinal": 7, "editable_fields": []}]
            """)
        .insert(guideGen());
    ReviewFixtures.view(ANIME_ID, 9, "ko", battle)
        .status("validated")
        .cardTargets(
            """
            [{"view_path": "battle.1", "fold_key": "36:battle:other", "fact_path": "battle.0",
              "episode_ordinal": 7, "editable_fields": []}]
            """)
        .insert(guideGen());
    ReviewFixtures.insertCardSource(
        guideGen(),
        ANIME_ID,
        9,
        "ko",
        battle,
        "battle.1",
        "36:battle:other",
        "battle.0",
        7,
        """
        [{"fold_key": "36:battle:raid#2", "episode_ordinal": 7, "fact_path": "battle.0", "fields": {}}]
        """);
    FactFixtures.enqueue(
        guideGen(),
        FactFixtures.targetKey(ANIME_ID, 7, battle),
        "{\"fold_key\": \"36:battle:raid\", \"episode_ordinal\": 7, \"remove\": true}",
        "admin-other");

    assertSurfaces(9, "en", battle, 1);
    assertSurfaces(9, "ko", battle, 1);
    assertSurfaces(9, "en", BLOCK, 0);
  }

  private void assertSurfaces(int boundary, String lang, int expected) {
    assertSurfaces(boundary, lang, BLOCK, expected);
  }

  /** 네 표면이 같은 수를 말하는가 — 목록 배지·일괄 자격, 상세 대기 수, 대상 뷰 좁히기. */
  private void assertSurfaces(int boundary, String lang, String block, int expected) {
    String key = "%d:%d:%s:%s".formatted(ANIME_ID, boundary, lang, block);
    assertThat(get("/v1/views/" + key))
        .bodyJson()
        .extractingPath("$.pendingCommandCount")
        .as("상세 %s", key)
        .isEqualTo(expected);
    assertThat(
            mvc.get()
                .uri("/v1/anime/{animeId}/pending-commands?viewKey={viewKey}", ANIME_ID, key)
                .session(session())
                .exchange())
        .bodyJson()
        .extractingPath("$.items.length()")
        .as("좁힌 목록 %s", key)
        .isEqualTo(expected);
    assertThat(get("/v1/anime/%d/views?boundary=%d&lang=%s".formatted(ANIME_ID, boundary, lang)))
        .bodyJson()
        .extractingPath("$.items[?(@.blockType == '%s')].isBatchApprovable".formatted(block))
        .as("일괄 자격 %s", key)
        .isEqualTo(List.of(expected == 0));
  }

  private void view(int boundary, String lang, int episode) {
    ReviewFixtures.view(ANIME_ID, boundary, lang, BLOCK)
        .status("validated")
        .cardTargets(
            """
            [{"view_path": "timeline.0", "fold_key": "%s", "fact_path": "timeline.0",
              "episode_ordinal": %d, "editable_fields": ["title"]}]
            """
                .formatted(KEY, episode))
        .insert(guideGen());
  }

  private static String viewKey(int boundary, String lang) {
    return "%d:%d:%s:%s".formatted(ANIME_ID, boundary, lang, BLOCK);
  }

  private MvcTestResult promote(List<String> viewKeys) {
    String keys = String.join(", ", viewKeys.stream().map(key -> "\"" + key + "\"").toList());
    return mvc.post()
        .uri("/v1/views/promote")
        .contentType(MediaType.APPLICATION_JSON)
        .content("{\"viewKeys\": [%s], \"targetStatus\": \"approved\"}".formatted(keys))
        .session(session())
        .exchange();
  }

  private MvcTestResult get(String uri) {
    return mvc.get().uri(uri).session(session()).exchange();
  }

  private static MockHttpSession session() {
    return AdminSessionTestSupport.authenticatedSession(
        AdminSessionTestSupport.ACCOUNT_ID, Instant.now());
  }

  private JdbcClient guideGen() {
    return JdbcClient.create(guideGenDataSource);
  }
}
