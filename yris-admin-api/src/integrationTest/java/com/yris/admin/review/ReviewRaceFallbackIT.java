package com.yris.admin.review;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;

import com.yris.admin.common.exception.ErrorCode;
import com.yris.admin.crossdb.guidegen.repository.ReviewQueueViewRepository;
import com.yris.admin.crossdb.guidegen.repository.ReviewQueueViewRepository.ReviewStateRow;
import com.yris.admin.review.dto.interdomain.command.ConfirmQuarantineHoldCommand;
import com.yris.admin.review.dto.interdomain.command.PromoteViewsCommand;
import com.yris.admin.review.exception.ReviewException;
import com.yris.admin.review.exception.ReviewException.Conflict;
import com.yris.admin.review.service.ReviewService;
import com.yris.admin.testsupport.PostgresSpringBootTest;
import java.util.List;
import java.util.Optional;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/**
 * 사전 판정과 계약 호출 <strong>사이</strong>에 상태가 바뀌면 어떻게 되는가.
 *
 * <p>정상 경로에서는 판정이 4xx로 선차단하므로 계약의 0행 거절은 나오지 않는다. 그런데 그 판정과 호출 사이에는 짧은 창이 있고, 재물질화 강등이나 다른 어드민의 해제가
 * 실제로 그 창에서 일어난다 — 그 경합이 «성공»으로 기록되면 화면은 승인됐다고 그리는데 저장소는 아니다.
 *
 * <p>경합을 시간으로 재현할 수는 없으므로 <strong>판정만 낡게</strong> 만든다: 상태 조회를 가짜로 갈아 끼워 «아직 적격»이라고 답하게 하고, 데이터베이스에는
 * 부적격 판을 둔다. 계약 함수는 진짜라서 진짜로 0행을 돌려주고, 그 반환 검사가 409로 접히는지가 이 검사의 대상이다.
 */
@PostgresSpringBootTest
class ReviewRaceFallbackIT {

  private static final long ANIME_ID = 21L;
  private static final String ACTOR = "admin-example";

  @Autowired private ReviewService reviewService;

  @MockitoBean private ReviewQueueViewRepository reviewQueueViewRepository;

  @Autowired
  @Qualifier("guideGenDataSource")
  private DataSource guideGenDataSource;

  @AfterEach
  void clearFixtures() {
    ReviewFixtures.clear(guideGen());
  }

  /** 케이스 24 — 판정 통과 뒤 강등이 끼면 계약이 빈 배열을 주고, 행 수 불일치가 409로 접힌다. */
  @Test
  @DisplayName("판정 뒤 초안으로 내려간 뷰의 승인은 계약 0행이 409 transition-conflict로 접힌다")
  void mapsAtomicMismatchToTransitionConflict() {
    ReviewFixtures.view(ANIME_ID, 3, "en", "timeline").status("draft").insert(guideGen());
    ReviewStateRow stale = state("en", "timeline", "validated", false);
    given(reviewQueueViewRepository.findStates(anyLong(), anyInt())).willReturn(List.of(stale));

    assertThatThrownBy(
            () ->
                reviewService.promote(
                    new PromoteViewsCommand(List.of("21:3:en:timeline"), "approved", null, ACTOR)))
        .isInstanceOfSatisfying(
            ReviewException.class,
            exception -> {
              assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.TRANSITION_CONFLICT);
              assertThat(exception.getProperties().get(ReviewException.CONFLICTS_PROPERTY))
                  .isEqualTo(List.of(new Conflict("21:3:en:timeline", "status")));
            });
    assertThat(statusOf("en", "timeline")).as("아무것도 전이되지 않았다").isEqualTo("draft");
  }

  /**
   * 판정 통과 뒤 원어 형제가 강등되면 계약의 동반 승인 가드가 예외로 거절한다 — 그 문면을 409 source-not-approvable로 접고, 본 전이·동반 전이가
   * 전부 되돌아가며 전이 장부에 아무 행도 남지 않는다. 사전 판정은 이 경로에 닿을 수 없으므로 판정만 낡게 만들어 계약의 실제 RAISE를 탄다.
   */
  @Test
  @DisplayName("판정 뒤 원어 형제가 강등된 번역 뷰의 승인은 계약 동반 가드가 409 source-not-approvable로 접히고 전량 롤백된다")
  void mapsCompanionGuardRejection() {
    ReviewFixtures.view(ANIME_ID, 3, "ko", "timeline").status("validated").insert(guideGen());
    ReviewFixtures.view(ANIME_ID, 3, "en", "timeline").status("draft").insert(guideGen());
    ReviewStateRow ko = state("ko", "timeline", "validated", false);
    ReviewStateRow staleEn = state("en", "timeline", "validated", false);
    given(reviewQueueViewRepository.findStates(anyLong(), anyInt()))
        .willReturn(List.of(ko, staleEn));

    assertThatThrownBy(
            () ->
                reviewService.promote(
                    new PromoteViewsCommand(List.of("21:3:ko:timeline"), "approved", null, ACTOR)))
        .isInstanceOfSatisfying(
            ReviewException.class,
            exception -> {
              assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.TRANSITION_CONFLICT);
              assertThat(exception.getProperties().get(ReviewException.CONFLICTS_PROPERTY))
                  .isEqualTo(List.of(new Conflict("21:3:ko:timeline", "source-not-approvable")));
            });
    assertThat(statusOf("ko", "timeline")).as("본 전이가 되돌아갔다").isEqualTo("validated");
    assertThat(statusOf("en", "timeline")).as("원어 형제는 그대로 초안").isEqualTo("draft");
    assertThat(
            guideGen()
                .sql("SELECT count(*) FROM view_status_transition WHERE actor = :actor")
                .param("actor", ACTOR)
                .query(Long.class)
                .single())
        .as("거절된 승인은 전이 장부에 흔적을 남기지 않는다 — 픽스처 INSERT 행은 행위자가 다르다")
        .isZero();
  }

  /** 케이스 60 — 판정 뒤 검역이 풀리면 확인 스탬프가 0행으로 끝나고 같은 사유로 거절한다. */
  @Test
  @DisplayName("판정 뒤 검역이 풀린 뷰의 유지 확인은 계약 0행이 409 no-quarantine으로 접힌다")
  void mapsZeroRowHoldToNoQuarantine() {
    ReviewFixtures.view(ANIME_ID, 3, "ko", "timeline").insert(guideGen());
    ReviewStateRow stale = state("ko", "timeline", "draft", true);
    given(reviewQueueViewRepository.findState(anyLong(), anyInt(), anyString(), anyString()))
        .willReturn(Optional.of(stale));

    assertThatThrownBy(
            () ->
                reviewService.confirmQuarantineHold(
                    new ConfirmQuarantineHoldCommand("21:3:ko:timeline", ACTOR)))
        .isInstanceOfSatisfying(
            ReviewException.class,
            exception -> assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.NO_QUARANTINE));
    assertThat(
            guideGen()
                .sql("SELECT quarantine_confirmed_by FROM materialized_view")
                .query(String.class)
                .optional()
                .orElse(null))
        .as("거절된 확인은 스탬프를 남기지 않는다")
        .isNull();
  }

  /** 낡은 판정 — 데이터베이스와 다른 상태를 말한다. */
  private static ReviewStateRow state(
      String lang, String blockType, String status, boolean forwardBleed) {
    ReviewStateRow row = mock(ReviewStateRow.class);
    given(row.getAnimeId()).willReturn(ANIME_ID);
    given(row.getBoundaryN()).willReturn(3);
    given(row.getLang()).willReturn(lang);
    given(row.getBlockType()).willReturn(blockType);
    given(row.getStatus()).willReturn(status);
    given(row.getSignalForwardBleed()).willReturn(forwardBleed);
    given(row.getVersion()).willReturn(1);
    return row;
  }

  private String statusOf(String lang, String blockType) {
    return guideGen()
        .sql(
            """
            SELECT mv.status FROM materialized_view mv
              JOIN materialized_view_active ap
                ON ap.anime_id = mv.anime_id AND ap.boundary_n = mv.boundary_n
               AND ap.lang = mv.lang AND ap.block_type = mv.block_type
               AND ap.active_version = mv.version
             WHERE mv.anime_id = :animeId AND mv.boundary_n = 3
               AND mv.lang = :lang AND mv.block_type = :blockType
            """)
        .param("animeId", ANIME_ID)
        .param("lang", lang)
        .param("blockType", blockType)
        .query(String.class)
        .single();
  }

  private JdbcClient guideGen() {
    return JdbcClient.create(guideGenDataSource);
  }
}
