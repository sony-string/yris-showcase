package com.yris.admin.activity;

import static org.assertj.core.api.Assertions.assertThat;

import com.yris.admin.job.GuideGenJobFixtures;
import com.yris.admin.reveal.NameRevealFixtures;
import com.yris.admin.reveal.NameRevealFixtures.ChangeSeed;
import com.yris.admin.testsupport.AdminSessionTestSupport;
import com.yris.admin.testsupport.PostgresSpringBootTest;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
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
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

/**
 * 공개 회차 변경 기록을 <strong>실제 계약 뷰 위에서</strong> 돌린다 — 정렬·필드·쪽·없는 작품.
 *
 * <p>원천 행은 변경 기록 표에 직접 넣고 응답은 HTTP로 읽는다. 연결 실패(503)는 실 DB로 재현할 수 없어 명령 기록과 같은 장치(읽기 전용 트랜잭션 템플릿의 예외
 * 접기)에 기댄다.
 */
@PostgresSpringBootTest
@AutoConfigureMockMvc
class ActivityRevealsIT {

  private static final long ANIME_ID = 54L;
  private static final long UNREGISTERED_ANIME_ID = 58L;
  private static final String REVEALS = "/v1/anime/%d/activities/reveals";
  private static final OffsetDateTime BASE_TIME =
      OffsetDateTime.of(2026, 10, 20, 0, 0, 0, 0, ZoneOffset.UTC);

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
    NameRevealFixtures.clear(guideGen());
    GuideGenJobFixtures.clear(guideGen());
  }

  /**
   * 케이스 26 — 저장·되돌리기·고정 풀림이 시각 내림으로 섞인다. 같은 시각은 변경 번호 내림이다. 고정 풀림은 행위자가 파이프라인이고 늘어난 표기·잡 번호를 싣는다.
   * 정책 줄이 지워진 기록은 대표 표기가 비고 종류는 키 모양으로 정한다.
   */
  @Test
  @DisplayName("저장·되돌리기·고정 풀림이 시각 내림 → 변경 번호 내림으로 섞이고 필드가 계약 열 그대로 실린다")
  void listsChangesNewestFirst() {
    NameRevealFixtures.policy(ANIME_ID, "Nami").revealStart(3).insert(guideGen());
    String jobId = UUID.randomUUID().toString();
    long save =
        NameRevealFixtures.insertChange(
            guideGen(), ChangeSeed.save(ANIME_ID, "Nami", "Nami", 5, 3, "admin-example", BASE_TIME));
    long released =
        NameRevealFixtures.insertChange(
            guideGen(),
            ChangeSeed.pinReleased(
                ANIME_ID,
                "Nami",
                "Nami",
                3,
                1,
                List.of("Nami-san"),
                jobId,
                BASE_TIME.plusHours(2)));
    long revert =
        NameRevealFixtures.insertChange(
            guideGen(),
            new ChangeSeed(
                ANIME_ID,
                "54:ability:gomu",
                "54:ability:gomu",
                "revert",
                2,
                2,
                "manual",
                null,
                List.of(),
                "admin-example3",
                "자동값으로",
                null,
                BASE_TIME.plusHours(2)));

    MvcTestResult result = get(REVEALS.formatted(ANIME_ID));

    assertThat(result)
        .hasStatusOk()
        .bodyJson()
        .extractingPath("$.page.items[*].changeId")
        .asArray()
        .containsExactly((int) revert, (int) released, (int) save);
    assertThat(result)
        .bodyJson()
        .isLenientlyEqualTo(
            """
            {"page": {"page": 1, "size": 20, "totalCount": 3, "items": [
              {"nameKey": "54:ability:gomu", "groupKey": "54:ability:gomu", "kind": "ability",
               "surface": null, "changeKind": "revert", "before": 2, "after": 2,
               "beforeBasis": "manual", "afterBasis": null, "addedSurfaces": [],
               "actor": "admin-example3", "reason": "자동값으로", "jobId": null,
               "createdAt": "2026-10-20T02:00:00Z"},
              {"nameKey": "Nami", "groupKey": "Nami", "kind": "person", "surface": "Nami",
               "changeKind": "pin_released", "before": 3, "after": 1,
               "beforeBasis": "manual", "afterBasis": "subtitle", "addedSurfaces": ["Nami-san"],
               "actor": "pipeline", "reason": null, "jobId": "%s"},
              {"changeKind": "save", "actor": "admin-example", "reason": "검수 결과",
               "createdAt": "2026-10-20T00:00:00Z"}]}}
            """
                .formatted(jobId));
  }

  /** 케이스 27 — 쪽 번호 위반은 400, 범위 밖 쪽은 빈 목록과 전체 수, 등록 표면에 없는 작품은 404. */
  @Test
  @DisplayName("page=0은 400 invalid-request, 범위 밖 쪽은 오프셋이 int를 넘어도 빈 목록, 없는 작품은 404 not-found")
  void rejectsAndPages() {
    for (int index = 0; index < 21; index++) {
      NameRevealFixtures.insertChange(
          guideGen(),
          ChangeSeed.save(
              ANIME_ID,
              "Nami",
              "Nami",
              index,
              index + 1,
              "admin-example",
              BASE_TIME.plusMinutes(index)));
    }

    assertThat(get(REVEALS.formatted(ANIME_ID) + "?page=0"))
        .hasStatus(400)
        .bodyJson()
        .extractingPath("$.type")
        .isEqualTo("invalid-request");
    assertThat(get(REVEALS.formatted(ANIME_ID) + "?page=2"))
        .hasStatusOk()
        .bodyJson()
        .extractingPath("$.page.items")
        .asArray()
        .hasSize(1);
    for (String page : List.of("3", "107374184", String.valueOf(Integer.MAX_VALUE))) {
      MvcTestResult beyond = get(REVEALS.formatted(ANIME_ID) + "?page=" + page);
      assertThat(beyond).as(page).hasStatusOk();
      assertThat(beyond).bodyJson().extractingPath("$.page.items").asArray().isEmpty();
      assertThat(beyond).bodyJson().extractingPath("$.page.totalCount").isEqualTo(21);
      assertThat(beyond).bodyJson().extractingPath("$.page.page").isEqualTo(Integer.parseInt(page));
    }
    assertThat(get(REVEALS.formatted(UNREGISTERED_ANIME_ID)))
        .hasStatus(404)
        .bodyJson()
        .extractingPath("$.type")
        .isEqualTo("not-found");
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
