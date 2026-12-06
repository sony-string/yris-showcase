package com.yris.admin.publish;

import static org.assertj.core.api.Assertions.assertThat;

import com.yris.admin.DatabaseCleaner;
import com.yris.admin.blocklayout.BlockLayoutFixtures;
import com.yris.admin.common.exception.ErrorCode;
import com.yris.admin.publish.dto.interdomain.query.ComparisonQuery;
import com.yris.admin.publish.dto.interdomain.query.PublishAxisQuery;
import com.yris.admin.publish.dto.interdomain.result.ComparisonResult;
import com.yris.admin.publish.dto.interdomain.result.PublishAxisResult;
import com.yris.admin.publish.exception.PublishException;
import com.yris.admin.publish.service.PublishAxisService;
import com.yris.admin.testsupport.PostgresSpringBootTest;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import javax.sql.DataSource;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * 게시 축 조회와 판 비교를 <strong>실제 두 표면 위에서</strong> 돌린다.
 *
 * <p>이 조회의 값은 계약 뷰와 서빙 축을 맞춰 본 결과라 목으로는 아무것도 확인되지 않는다. 특히 <strong>언어 축이 셋으로 갈리는 성질</strong>은 두 언어의
 * 실제 행이 함께 있어야만 드러난다 — 표는 선택 언어, 지표와 격리 안내는 양 언어 합산이다.
 */
@PostgresSpringBootTest
class PublishAxisQueryIT {

  private static final String KO = "ko";
  private static final String EN = "en";
  private static final String SUMMARY = "episode-summary";
  private static final String CLUE_BOARD = "clue-board";
  private static final String TIMELINE = "timeline";

  @Autowired private PublishAxisService publishAxisService;

  @Autowired
  @Qualifier("coreDataSource")
  private DataSource coreDataSource;

  @Autowired
  @Qualifier("guideGenDataSource")
  private DataSource guideGenDataSource;

  @AfterEach
  void clearBothDatabases() {
    PublishFixtures.clear(guideGen());
    new DatabaseCleaner(new JdbcTemplate(coreDataSource)).clear();
  }

  @Nested
  @DisplayName("블록 표")
  class Rows {

    /** 케이스 1·2 — 표에 서는 것은 사람 승인을 거친 두 상태뿐이다(SD-9). */
    @Test
    @DisplayName("표 모수는 approved·published 둘뿐이고 나머지 셋은 실리지 않는다")
    void tableCarriesApprovedAndPublishedOnly() {
      long animeId = loadedAnime(12);
      PublishFixtures.insertApproved(guideGen(), animeId, 12, KO, SUMMARY);
      PublishFixtures.insertView(
          guideGen(),
          animeId,
          12,
          KO,
          CLUE_BOARD,
          PublishFixtures.PUBLISHED,
          PublishFixtures.DEFAULT_PAYLOAD,
          Instant.now(),
          null);
      PublishFixtures.insertView(
          guideGen(),
          animeId,
          12,
          KO,
          TIMELINE,
          PublishFixtures.DRAFT,
          PublishFixtures.DEFAULT_PAYLOAD,
          null,
          null);
      PublishFixtures.insertView(
          guideGen(),
          animeId,
          12,
          KO,
          "world-memo",
          PublishFixtures.VALIDATED,
          PublishFixtures.DEFAULT_PAYLOAD,
          null,
          null);
      PublishFixtures.insertView(
          guideGen(),
          animeId,
          12,
          KO,
          "battle-record",
          PublishFixtures.HIDDEN,
          PublishFixtures.DEFAULT_PAYLOAD,
          null,
          null);

      PublishAxisResult result = axis(animeId, "12", KO);

      assertThat(result.rows())
          .extracting(PublishAxisResult.Row::blockType, PublishAxisResult.Row::status)
          .containsExactlyInAnyOrder(
              org.assertj.core.groups.Tuple.tuple(SUMMARY, PublishFixtures.APPROVED),
              org.assertj.core.groups.Tuple.tuple(CLUE_BOARD, PublishFixtures.PUBLISHED));
    }

    /** 케이스 3 — 그 경계에 승인된 것이 하나도 없으면 표도 대기도 비어 있다. */
    @Test
    @DisplayName("승인 0건인 경계는 표가 비고 게시 대기가 0이다")
    void emptyBoundaryCarriesNoRowAndNoPending() {
      long animeId = loadedAnime(12);
      PublishFixtures.insertApproved(guideGen(), animeId, 12, KO, SUMMARY);

      PublishAxisResult result = axis(animeId, "7", KO);

      assertThat(result.rows()).isEmpty();
      assertThat(result.metrics().pending()).isZero();
      assertThat(result.pendingItems()).isEmpty();
    }

    /** 케이스 11 — 격리는 신호가 아니라 배제다. 셈에 들지 않는다. */
    @Test
    @DisplayName("신호 셈은 격리를 뺀 다섯 중 참인 개수다")
    void signalCountExcludesIsolation() {
      long animeId = loadedAnime(12);
      PublishFixtures.insertApproved(guideGen(), animeId, 12, KO, SUMMARY);
      PublishFixtures.turnOnSignals(
          guideGen(), animeId, 12, KO, SUMMARY, true, false, true, false, false);

      assertThat(axis(animeId, "12", KO).rows())
          .singleElement()
          .extracting(PublishAxisResult.Row::signalCount)
          .isEqualTo(2);
    }

    /** 케이스 12 — 「현재 게시본」은 판 축이 가장 늦은 판이다(ARCH §6 D-2). */
    @Test
    @DisplayName("현재 게시본은 게시 시각이 가장 늦은 판을 가리킨다")
    void currentPublishedFollowsTheVersionAxis() {
      long animeId = loadedAnime(12);
      Instant first = Instant.now().minus(2, ChronoUnit.HOURS);
      Instant second = Instant.now().minus(1, ChronoUnit.HOURS);
      // 판 1·2는 나갔고 판 3은 아직 안 나갔다.
      PublishFixtures.insertView(
          guideGen(),
          animeId,
          12,
          KO,
          SUMMARY,
          PublishFixtures.PUBLISHED,
          PublishFixtures.DEFAULT_PAYLOAD,
          first,
          null);
      PublishFixtures.insertView(
          guideGen(),
          animeId,
          12,
          KO,
          SUMMARY,
          PublishFixtures.PUBLISHED,
          PublishFixtures.DEFAULT_PAYLOAD,
          second,
          null);
      PublishFixtures.insertView(
          guideGen(),
          animeId,
          12,
          KO,
          SUMMARY,
          PublishFixtures.APPROVED,
          PublishFixtures.DEFAULT_PAYLOAD,
          null,
          null);

      PublishAxisResult.PublishedVersion current =
          axis(animeId, "12", KO).rows().getFirst().currentPublished();

      assertThat(current).isNotNull();
      assertThat(current.version()).isEqualTo(2);
      assertThat(current.publishedAt()).isCloseTo(second, Assertions.within(1, ChronoUnit.SECONDS));
    }

    /** 케이스 13 — 한 번도 안 나간 블록의 「현재 게시본」은 없음이다(US-6.2). */
    @Test
    @DisplayName("게시 이력이 없으면 현재 게시본이 null이다")
    void currentPublishedIsNullWithoutHistory() {
      long animeId = loadedAnime(12);
      PublishFixtures.insertApproved(guideGen(), animeId, 12, KO, SUMMARY);

      assertThat(axis(animeId, "12", KO).rows().getFirst().currentPublished()).isNull();
    }

    /**
     * 케이스 13-1 — 되돌린 뒤에도 <strong>판 축 최신</strong>을 답한다.
     *
     * <p>지금 실제로 나가는 것은 되돌아간 판 1인데 이 값은 판 2를 가리킨다. 알려진 한계이며(SPEC §8 9~11) 여기서 보정하지 않는다 — 이 단언이 현재
     * 산식을 못 박아, 나중의 정정이 «우연히 바뀐 것»이 아니라 의도된 변경으로 드러나게 한다.
     */
    @Test
    @DisplayName("되돌리기 뒤에도 판 축 최신을 답한다 — 활성 판을 보지 않는다")
    void currentPublishedIgnoresTheActivePointer() {
      long animeId = loadedAnime(12);
      Instant first = Instant.now().minus(2, ChronoUnit.HOURS);
      Instant second = Instant.now().minus(1, ChronoUnit.HOURS);
      PublishFixtures.insertView(
          guideGen(),
          animeId,
          12,
          KO,
          SUMMARY,
          PublishFixtures.PUBLISHED,
          PublishFixtures.DEFAULT_PAYLOAD,
          first,
          null);
      PublishFixtures.insertView(
          guideGen(),
          animeId,
          12,
          KO,
          SUMMARY,
          PublishFixtures.PUBLISHED,
          PublishFixtures.DEFAULT_PAYLOAD,
          second,
          null);
      PublishFixtures.rollbackActiveVersion(guideGen(), animeId, 12, KO, SUMMARY, 1);

      assertThat(axis(animeId, "12", KO).rows().getFirst().currentPublished().version())
          .as("되돌린 판 1이 아니라 판 축 최신인 판 2")
          .isEqualTo(2);
    }
  }

  @Nested
  @DisplayName("경계 축")
  class BoundaryAxis {

    /** 케이스 4·5 — 상한은 <strong>적재된</strong> 최대 회차이지 작품의 총 화수가 아니다. */
    @Test
    @DisplayName("경계 상한은 적재된 최대 통산 회차이고 총 화수를 쓰지 않는다")
    void maxComesFromLoadedEpisodesNotTotalEpisodes() {
      long animeId = loadedAnime(12);
      PublishFixtures.setTotalEpisodes(core(), animeId, 24);

      PublishAxisResult result = axis(animeId, null, KO);

      assertThat(result.boundary().max()).isEqualTo(12);
      assertThat(result.boundary().selected()).isEqualTo(12);
    }

    /** 케이스 6 — 회차가 0건이면 경계 축이 성립하지 않는다. */
    @Test
    @DisplayName("회차가 0건이면 경계 축 세 값이 전부 null이다")
    void boundaryIsNullWhenNoEpisodeIsLoaded() {
      long animeId = BlockLayoutFixtures.insertAnime(core());

      PublishAxisResult result = axis(animeId, null, KO);

      assertThat(result.boundary().max()).isNull();
      assertThat(result.boundary().selected()).isNull();
      assertThat(result.boundary().episodeId()).isNull();
      assertThat(result.episodeVisibility()).isNull();
      assertThat(result.meta().loadedEpisodeCount()).isZero();
      assertThat(result.rows()).isEmpty();
      assertThat(result.pendingItems()).isEmpty();
      assertThat(result.metrics().generatedViews()).isZero();
      assertThat(result.excludedIsolated().count()).isZero();
    }

    /** 케이스 14 — 「이 회차 가리기」가 짚을 식별자와 그 회차의 노출 상태가 함께 실린다(FR-15 · SD-10). */
    @Test
    @DisplayName("경계 회차의 식별자와 노출 상태가 함께 실린다")
    void carriesEpisodeIdentityAndVisibility() {
      long animeId = loadedAnime(12);

      PublishAxisResult result = axis(animeId, "12", KO);

      assertThat(result.boundary().episodeId()).isNotNull();
      assertThat(result.episodeVisibility()).isEqualTo("opened");
    }

    /** 케이스 15 — 적재 범위 밖 경계는 «그 회차가 없다»이지 «요청이 틀렸다»가 아니다. */
    @Test
    @DisplayName("경계가 적재 범위를 벗어나면 404다")
    void boundaryOutsideLoadedRangeIsNotFound() {
      long animeId = loadedAnime(12);

      assertThat(errorOf(animeId, "999", KO)).isEqualTo(ErrorCode.EPISODE_NOT_FOUND);
      assertThat(errorOf(animeId, "0", KO)).isEqualTo(ErrorCode.EPISODE_NOT_FOUND);
    }

    /** 케이스 16 — 어휘 밖 언어는 요청을 고칠 수 있는 실패라 400이다. */
    @Test
    @DisplayName("언어가 어휘 밖이면 400이다")
    void unknownLanguageIsInvalidRequest() {
      long animeId = loadedAnime(12);

      assertThat(errorOf(animeId, "12", "jp")).isEqualTo(ErrorCode.INVALID_REQUEST);
    }

    /** 케이스 17 — 서빙 축에 없는 작품. */
    @Test
    @DisplayName("작품이 없으면 404다")
    void missingAnimeIsNotFound() {
      assertThat(errorOf(999_999L, null, KO)).isEqualTo(ErrorCode.ANIME_NOT_FOUND);
    }
  }

  @Nested
  @DisplayName("언어 축")
  class LanguageAxis {

    /** 케이스 7·8·8-1 — 지표는 양 언어 합산, 표와 업로드 목록은 선택 언어다. */
    @Test
    @DisplayName("지표는 양 언어를 합산하고 표·업로드 목록은 선택 언어만 담는다")
    void metricsSpanBothLanguagesWhileListsDoNot() {
      long animeId = loadedAnime(12);
      for (String lang : new String[] {KO, EN}) {
        PublishFixtures.insertApproved(guideGen(), animeId, 12, lang, SUMMARY);
        PublishFixtures.insertApproved(guideGen(), animeId, 12, lang, CLUE_BOARD);
        PublishFixtures.insertApproved(guideGen(), animeId, 12, lang, TIMELINE);
      }

      PublishAxisResult result = axis(animeId, "12", KO);

      assertThat(result.metrics().generatedViews()).as("양 언어 6건").isEqualTo(6);
      assertThat(result.metrics().pending()).as("양 언어 6건").isEqualTo(6);
      assertThat(result.rows()).as("선택 언어 3건").hasSize(3);
      assertThat(result.pendingItems()).as("선택 언어 3건 — 6건이 아니다").hasSize(3);
      assertThat(result.pendingItems())
          .allSatisfy(item -> assertThat(item.viewKey()).contains(":" + KO + ":"));
    }

    /**
     * 케이스 8-2 — <strong>반대 언어만</strong> 격리된 뷰도 제외 사실이 보인다.
     *
     * <p>선택 언어로 좁히면 이 사실이 화면에서 사라진다. 실행은 두 언어를 함께 올리므로, 어드민은 «6건 올린다»고 읽은 뒤 5건이 나가는 것을 보게 된다.
     */
    @Test
    @DisplayName("반대 언어만 격리돼도 제외 안내에 잡힌다")
    void isolationOnTheOtherLanguageStillShows() {
      long animeId = loadedAnime(12);
      PublishFixtures.insertApproved(guideGen(), animeId, 12, KO, SUMMARY);
      PublishFixtures.insertIsolated(guideGen(), animeId, 12, EN, SUMMARY, "oversize_400kb");

      PublishAxisResult result = axis(animeId, "12", KO);

      assertThat(result.excludedIsolated().count()).isEqualTo(1);
      assertThat(result.excludedIsolated().reasons()).containsExactly("oversize_400kb");
    }
  }

  @Nested
  @DisplayName("격리")
  class Isolation {

    /** 케이스 9·10 — 격리된 뷰는 표와 업로드 목록 양쪽에서 빠지고 건수·사유만 남는다(FR-5). */
    @Test
    @DisplayName("격리된 뷰는 표·업로드 목록에서 빠지고 사유로만 안내된다")
    void isolatedViewsAreExcludedFromBothLists() {
      long animeId = loadedAnime(12);
      PublishFixtures.insertApproved(guideGen(), animeId, 12, KO, SUMMARY);
      PublishFixtures.insertIsolated(guideGen(), animeId, 12, KO, CLUE_BOARD, "oversize_400kb");

      PublishAxisResult result = axis(animeId, "12", KO);

      assertThat(result.rows())
          .extracting(PublishAxisResult.Row::blockType)
          .containsExactly(SUMMARY);
      assertThat(result.pendingItems())
          .allSatisfy(item -> assertThat(item.viewKey()).doesNotContain(CLUE_BOARD));
      assertThat(result.excludedIsolated().count()).isEqualTo(1);
      assertThat(result.excludedIsolated().reasons()).containsExactly("oversize_400kb");
    }

    /** 사유가 없는 격리 행도 건수에는 든다 — 없는 코드를 지어내지 않는다. */
    @Test
    @DisplayName("사유 코드가 없는 격리 행은 건수에만 든다")
    void isolationWithoutReasonStillCounts() {
      long animeId = loadedAnime(12);
      PublishFixtures.insertIsolated(guideGen(), animeId, 12, KO, SUMMARY, null);

      PublishAxisResult result = axis(animeId, "12", KO);

      assertThat(result.excludedIsolated().count()).isEqualTo(1);
      assertThat(result.excludedIsolated().reasons()).isEmpty();
    }
  }

  @Nested
  @DisplayName("판 비교")
  class Comparison {

    /** 케이스 64 — 좌우 본문 둘. */
    @Test
    @DisplayName("게시된 판과 활성 판의 본문을 나란히 낸다")
    void carriesBothSides() {
      long animeId = loadedAnime(12);
      PublishFixtures.insertView(
          guideGen(),
          animeId,
          12,
          KO,
          CLUE_BOARD,
          PublishFixtures.PUBLISHED,
          "{\"view\": {\"note\": \"old\"}}",
          Instant.now().minus(1, ChronoUnit.HOURS),
          null);
      PublishFixtures.insertView(
          guideGen(),
          animeId,
          12,
          KO,
          CLUE_BOARD,
          PublishFixtures.APPROVED,
          "{\"view\": {\"note\": \"new\"}}",
          null,
          null);

      ComparisonResult result = comparison(animeId, "12", KO, CLUE_BOARD);

      assertThat(result.blockType()).as("응답만 보고도 무엇의 본문인지 알 수 있어야 한다").isEqualTo(CLUE_BOARD);
      assertThat(result.current()).isNotNull();
      assertThat(result.current().version()).isEqualTo(1);
      assertThat(result.current().publishedAt()).as("왼쪽의 존재 조건이 곧 게시 이력이다").isNotNull();
      assertThat(result.current().payload().get("view").get("note").asString()).isEqualTo("old");
      assertThat(result.active()).isNotNull();
      assertThat(result.active().version()).isEqualTo(2);
      assertThat(result.active().payload().get("view").get("note").asString()).isEqualTo("new");
    }

    /** 케이스 65 — 한 번도 안 나간 블록은 왼쪽이 없다(US-6.2). */
    @Test
    @DisplayName("한 번도 나간 적이 없으면 왼쪽이 null이다")
    void currentSideIsNullWithoutHistory() {
      long animeId = loadedAnime(12);
      PublishFixtures.insertApproved(guideGen(), animeId, 12, KO, CLUE_BOARD);

      ComparisonResult result = comparison(animeId, "12", KO, CLUE_BOARD);

      assertThat(result.current()).isNull();
      assertThat(result.active()).isNotNull();
      assertThat(result.active().version()).isEqualTo(1);
    }

    /**
     * <strong>오른쪽은 비지 않는다</strong> — 그 뷰가 없으면 빈 오른쪽 대신 400이다.
     *
     * <p>화면의 스키마가 오른쪽을 필수로 받으므로 «값이 비었다»를 내려보내면 모달이 통째로 접힌다. 그리고 이 조합은 화면에서 도달할 수도 없다 — 비교 버튼은 표에 선
     * 행에만 붙고 그 행 자체가 활성 판의 존재 증거다. 그래서 답이 «올 수 없는 요청이 왔다»여야 한다.
     */
    @Test
    @DisplayName("그 경계·언어에 그 블록의 뷰가 없으면 400이다")
    void missingViewIsRejectedRatherThanReturnedEmpty() {
      long animeId = loadedAnime(12);
      PublishFixtures.insertApproved(guideGen(), animeId, 12, KO, CLUE_BOARD);

      assertThat(comparisonErrorOf(animeId, KO, TIMELINE))
          .as("어휘 안의 블록이지만 그 경계에 뷰가 없다")
          .isEqualTo(ErrorCode.INVALID_REQUEST);
      assertThat(comparisonErrorOf(animeId, EN, CLUE_BOARD))
          .as("같은 블록이라도 반대 언어에는 뷰가 없다")
          .isEqualTo(ErrorCode.INVALID_REQUEST);
    }

    /** 케이스 66 — 읽기 전용이다. 상태도 판 포인터도 바뀌지 않는다(SD-8). */
    @Test
    @DisplayName("비교 호출은 뷰 상태와 판 포인터를 바꾸지 않는다")
    void comparisonChangesNothing() {
      long animeId = loadedAnime(12);
      PublishFixtures.insertApproved(guideGen(), animeId, 12, KO, CLUE_BOARD);
      PublishFixtures.insertView(
          guideGen(),
          animeId,
          12,
          KO,
          CLUE_BOARD,
          PublishFixtures.APPROVED,
          PublishFixtures.DEFAULT_PAYLOAD,
          null,
          null);
      String before = viewStateDigest(animeId);

      comparison(animeId, "12", KO, CLUE_BOARD);

      assertThat(viewStateDigest(animeId)).isEqualTo(before);
    }

    /** 블록 종류는 필수다 — 생략하면 한 경계의 본문 스무 벌이 한 응답에 들어온다. */
    @Test
    @DisplayName("블록 종류를 생략하거나 어휘 밖이면 400이다")
    void blockTypeIsRequiredAndClosed() {
      long animeId = loadedAnime(12);

      assertThat(comparisonErrorOf(animeId, KO, null)).isEqualTo(ErrorCode.INVALID_REQUEST);
      assertThat(comparisonErrorOf(animeId, KO, "not-a-block"))
          .isEqualTo(ErrorCode.INVALID_REQUEST);
    }
  }

  /** 메타 게시가 끝난 작품 — 시즌 하나에 회차 {@code count}개, 통산 1부터. */
  private long loadedAnime(int count) {
    long animeId = BlockLayoutFixtures.insertAnime(core());
    long seasonId = BlockLayoutFixtures.insertSeason(core(), animeId, 1);
    BlockLayoutFixtures.insertEpisodes(core(), animeId, seasonId, 1, count);
    PublishFixtures.markMetaPublished(core(), animeId);
    return animeId;
  }

  private PublishAxisResult axis(long animeId, String boundary, String lang) {
    return publishAxisService.axis(new PublishAxisQuery(animeId, boundary, lang));
  }

  private ComparisonResult comparison(long animeId, String boundary, String lang, String block) {
    return publishAxisService.comparison(new ComparisonQuery(animeId, boundary, lang, block));
  }

  private ErrorCode errorOf(long animeId, String boundary, String lang) {
    return catchErrorCode(() -> axis(animeId, boundary, lang));
  }

  private ErrorCode comparisonErrorOf(long animeId, String lang, String blockType) {
    return catchErrorCode(() -> comparison(animeId, "12", lang, blockType));
  }

  private static ErrorCode catchErrorCode(Runnable call) {
    try {
      call.run();
    } catch (PublishException failure) {
      return failure.getErrorCode();
    }
    throw new AssertionError("호출이 실패하지 않았다 — 오류 코드를 확인할 수 없다");
  }

  /** 뷰 상태·판 포인터의 지문 — 읽기 전용임을 보는 케이스가 전후로 비교한다. */
  private String viewStateDigest(long animeId) {
    return guideGen()
        .sql(
            """
            SELECT string_agg(mv.block_type || ':' || mv.version || ':' || mv.status
                              || ':' || ap.active_version, ',' ORDER BY mv.version)
              FROM materialized_view mv
              JOIN materialized_view_active ap
                ON ap.anime_id = mv.anime_id AND ap.boundary_n = mv.boundary_n
               AND ap.lang = mv.lang AND ap.block_type = mv.block_type
             WHERE mv.anime_id = :animeId
            """)
        .param("animeId", animeId)
        .query(String.class)
        .single();
  }

  private JdbcClient core() {
    return JdbcClient.create(coreDataSource);
  }

  private JdbcClient guideGen() {
    return JdbcClient.create(guideGenDataSource);
  }
}
