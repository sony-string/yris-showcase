package com.yris.admin.cowatch;

import static com.yris.admin.cowatch.CowatchFixtures.FRIEREN_NETFLIX;
import static com.yris.admin.cowatch.CowatchFixtures.FRIEREN_TMDB;
import static com.yris.admin.cowatch.CowatchFixtures.collected;
import static com.yris.admin.cowatch.CowatchFixtures.frierenShow;
import static com.yris.admin.cowatch.CowatchFixtures.manualChecks;
import static com.yris.admin.cowatch.CowatchFixtures.netflix;
import static com.yris.admin.cowatch.CowatchFixtures.show;
import static com.yris.admin.cowatch.CowatchFixtures.video;
import static com.yris.admin.cowatch.CowatchFixtures.videos;
import static com.yris.admin.cowatch.CowatchTmdbCollectIT.assertFails;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.willAnswer;

import com.yris.admin.common.exception.ErrorCode;
import com.yris.admin.cowatch.CowatchFixtures.OurAnime;
import com.yris.admin.cowatch.dto.interdomain.command.ChangePublicationCommand;
import com.yris.admin.cowatch.dto.interdomain.command.CreateCowatchTitleCommand;
import com.yris.admin.cowatch.dto.interdomain.command.DeleteCowatchTitleCommand;
import com.yris.admin.cowatch.dto.interdomain.command.DetachNetflixTitleCommand;
import com.yris.admin.cowatch.dto.interdomain.command.RefreshTmdbCommand;
import com.yris.admin.cowatch.dto.interdomain.command.SaveEpisodeLinksCommand;
import com.yris.admin.cowatch.dto.interdomain.command.SaveEpisodeLinksCommand.Link;
import com.yris.admin.cowatch.dto.interdomain.command.UpdateRuntimeCommand;
import com.yris.admin.cowatch.dto.interdomain.result.CowatchTitleResult;
import com.yris.admin.cowatch.dto.interdomain.result.NetflixCollectResult;
import com.yris.admin.cowatch.exception.CowatchException;
import com.yris.admin.cowatch.service.CowatchAuditActions;
import com.yris.admin.cowatch.service.TmdbTvClient.ShowEpisode;
import java.time.Duration;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.node.BooleanNode;
import tools.jackson.databind.node.IntNode;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

/**
 * 동시성 — 작품 행 잠금(LD-2)과 부분 유일 인덱스(§5.5)가 겹친 쓰기를 어떻게 가르는가(SPEC §4 케이스
 * 25·67·75b·76·106·132·150·152~156·172).
 *
 * <p>순서를 우연에 맡기지 않는다. 저장소 스파이가 잠금 직전·직후·검사 직후에 멈춰 두 트랜잭션이 원하는 순서로 겹치게 만든다. TMDB 호출 도중의 쓰기는 가짜 클라이언트
 * 안에서 부른다(그 쓰기는 따로 커밋된다). 넷플릭스는 확장이 모은 뒤 올리므로 「수집과 올리기 사이」의 쓰기는 흐름이 잠그기 직전에 끼운다.
 */
class CowatchConcurrencyIT extends CowatchIntegrationTest {

  private final ExecutorService threads = Executors.newFixedThreadPool(2);

  @Test
  @DisplayName("케이스 25 — 같은 TMDB 동시 추가: 하나 200, 하나 409 + cowatchTitleId(인덱스 이름 변환)")
  void concurrentCreate() throws Exception {
    CyclicBarrier bothFetched = new CyclicBarrier(2);
    willAnswer(
            invocation -> {
              bothFetched.await(10, TimeUnit.SECONDS);
              return frierenShow(3);
            })
        .given(tmdbTvClient)
        .fetchShow(eq(FRIEREN_TMDB), any());

    List<Future<Object>> results =
        threads.invokeAll(
            List.of(outcome(() -> create(FRIEREN_TMDB)), outcome(() -> create(FRIEREN_TMDB))));

    List<Object> outcomes = values(results);
    long createdId =
        outcomes.stream()
            .filter(Long.class::isInstance)
            .map(Long.class::cast)
            .findFirst()
            .orElseThrow();
    assertThat(outcomes)
        .anySatisfy(
            outcome ->
                assertThat(outcome)
                    .isInstanceOfSatisfying(
                        CowatchException.class,
                        exception -> {
                          assertThat(exception.getErrorCode())
                              .isEqualTo(ErrorCode.COWATCH_TITLE_EXISTS);
                          assertThat(exception.getProperties())
                              .containsEntry("cowatchTitleId", createdId);
                        }));
  }

  @Test
  @DisplayName(
      "케이스 172 — 영화 12429 동시 추가: 하나 200, 하나 409 + 그 영화 cowatchTitleId"
          + "(인덱스 이름 cowatch_title_tmdb_id_key로 변환), 같은 번호의 TV는 별개")
  void concurrentMovieCreate() throws Exception {
    long tvId = fixtures.createTitle(CowatchFixtures.telefrancais());
    CyclicBarrier bothFetched = new CyclicBarrier(2);
    willAnswer(
            invocation -> {
              bothFetched.await(10, TimeUnit.SECONDS);
              return CowatchFixtures.ponyoMovie(100);
            })
        .given(tmdbTvClient)
        .fetchMovie(eq(CowatchFixtures.PONYO_TMDB), any());

    List<Future<Object>> results =
        threads.invokeAll(
            List.of(
                outcome(() -> createMovie(CowatchFixtures.PONYO_TMDB)),
                outcome(() -> createMovie(CowatchFixtures.PONYO_TMDB))));

    List<Object> outcomes = values(results);
    long createdId =
        outcomes.stream()
            .filter(Long.class::isInstance)
            .map(Long.class::cast)
            .findFirst()
            .orElseThrow();
    assertThat(createdId).isNotEqualTo(tvId);
    assertThat(outcomes)
        .anySatisfy(
            outcome ->
                assertThat(outcome)
                    .isInstanceOfSatisfying(
                        CowatchException.class,
                        exception -> {
                          assertThat(exception.getErrorCode())
                              .isEqualTo(ErrorCode.COWATCH_TITLE_EXISTS);
                          assertThat(exception.getProperties())
                              .containsEntry("cowatchTitleId", createdId);
                        }));
  }

  @Test
  @DisplayName("케이스 67 — 두 작품이 같은 넷플릭스 작품을 동시에 끼우면 한쪽 409 netflix-episode-in-use")
  void concurrentAttachOfSameNetflixTitle() throws Exception {
    long titleA = fixtures.createTitle(show(1L, "A", episodes(3)));
    long titleB = fixtures.createTitle(show(2L, "B", episodes(3)));
    ObjectNode sameTitle = netflix(FRIEREN_NETFLIX, "같은 작품", videos(1, 3));
    CyclicBarrier bothChecked = new CyclicBarrier(2);
    willAnswer(
            invocation -> {
              Object used = realAnswer(linkRepository).answer(invocation);
              bothChecked.await(10, TimeUnit.SECONDS);
              return used;
            })
        .given(linkRepository)
        .findVideoIdsUsedByOtherTitles(anyLong(), any(), anyCollection());

    List<Object> outcomes =
        values(
            threads.invokeAll(
                List.of(
                    outcome(() -> attach(titleA, sameTitle)),
                    outcome(() -> attach(titleB, sameTitle)))));

    assertThat(outcomes).filteredOn(String.class::isInstance).hasSize(1);
    assertThat(outcomes)
        .filteredOn(CowatchException.class::isInstance)
        .singleElement()
        .satisfies(
            exception ->
                assertThat(((CowatchException) exception).getErrorCode())
                    .isEqualTo(ErrorCode.NETFLIX_EPISODE_IN_USE));
  }

  @Test
  @DisplayName(
      "케이스 75b — 수집과 올리기 사이에 다른 어드민이 붙인 작품이 collected에 없으면 잠근 뒤 400, 그 작품 링크·last*·다시 수집 이력 그대로")
  void rejectsTitleAttachedBeforeUpload() {
    long titleId = fixtures.createTitle(frierenShow(38));
    fixtures.attach(titleId, netflix(FRIEREN_NETFLIX, "1기", videos(1, 28)), "WIKIDATA");
    testClock().advance(Duration.ofMinutes(5));
    // 서비스의 잠그기 전 검사는 1기만 보고 지나간다 — 2기는 그 뒤·잠금 전에 붙는다.
    beforeFirstLock(
        () -> fixtures.attach(titleId, netflix(81_726_715L, "2기", videos(29, 38)), "MANUAL"));
    long refreshes = auditCount(CowatchAuditActions.NETFLIX_REFRESH);

    assertFails(
        () ->
            fixtures.refresh(
                titleId, collected(netflix(FRIEREN_NETFLIX, "1기", videos(1, 27))), manualChecks()),
        ErrorCode.INVALID_REQUEST);

    assertThat(fixtures.linkOf(titleId, 28)).as("1기 병합도 없었다").isEqualTo(video(28));
    assertThat(fixtures.linkOf(titleId, 29)).isEqualTo(video(29));
    assertThat(fixtures.linkOf(titleId, 38)).isEqualTo(video(38));
    CowatchTitleResult result = titleService.detail(titleId);
    assertThat(result.lastError()).isNull();
    assertThat(result.lastCollectedAt()).isEqualTo(NOW);
    assertThat(auditCount(CowatchAuditActions.NETFLIX_REFRESH)).isEqualTo(refreshes);
  }

  @Test
  @DisplayName("케이스 106 — 다른 두 작품이 같은 우리 회차를 동시에 저장하면 한쪽 409(인덱스 이름)")
  void concurrentLinkSaves() throws Exception {
    OurAnime anime = fixtures.insertAnime(2);
    long titleA = fixtures.createTitle(show(1L, "A", episodes(2)));
    long titleB = fixtures.createTitle(show(2L, "B", episodes(2)));
    CyclicBarrier bothChecked = new CyclicBarrier(2);
    willAnswer(
            invocation -> {
              Object uses = realAnswer(episodeRepository).answer(invocation);
              bothChecked.await(10, TimeUnit.SECONDS);
              return uses;
            })
        .given(episodeRepository)
        .findEpisodeUsesByOtherTitles(anyLong(), anyCollection());

    List<Object> outcomes =
        values(
            threads.invokeAll(
                List.of(
                    outcome(() -> saveLink(titleA, anime, 1)),
                    outcome(() -> saveLink(titleB, anime, 1)))));

    assertThat(outcomes)
        .filteredOn(CowatchException.class::isInstance)
        .singleElement()
        .satisfies(
            exception ->
                assertThat(((CowatchException) exception).getErrorCode())
                    .isEqualTo(ErrorCode.EPISODE_LINK_CONFLICT));
  }

  @Test
  @DisplayName("케이스 132 — 켜기가 먼저 잠그면 삭제 409, 삭제가 먼저면 켜기 404")
  void publishAndDeleteRace() throws Exception {
    long first = fixtures.createTitle(frierenShow(2));
    assertThat(race(() -> publish(first), () -> delete(first)).get(1))
        .isInstanceOfSatisfying(
            CowatchException.class,
            exception ->
                assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.COWATCH_TITLE_PUBLISHED));

    long second = fixtures.createTitle(show(1L, "둘째", episodes(2)));
    assertThat(race(() -> delete(second), () -> publish(second)).get(1))
        .isInstanceOfSatisfying(
            CowatchException.class,
            exception ->
                assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.COWATCH_TITLE_NOT_FOUND));
  }

  @Test
  @DisplayName("케이스 150 — 두 어드민이 연결을 저장하면 나중에 잠근 쪽이 남고 이력은 두 줄")
  void lastLinkSaveWins() throws Exception {
    OurAnime anime = fixtures.insertAnime(2);
    long titleId = fixtures.createTitle(show(1L, "작품", episodes(2)));
    long before = auditCount();

    race(() -> saveLink(titleId, anime, 1), () -> saveLink(titleId, anime, 2));

    assertThat(fixtures.episodeRow(titleId, 1).get("episode_id")).isEqualTo(anime.episode(2));
    assertThat(auditCount()).isEqualTo(before + 2);
  }

  @Test
  @DisplayName("케이스 152 — TMDB 호출 중, 또는 수집과 올리기 사이에 저장한 러닝타임·직접 링크는 병합 뒤에도 남는다")
  void keepsManualWritesBetweenCollectAndUpload() {
    long titleId = fixtures.linkedFrieren();
    fixtures.execute(
        "UPDATE cowatch_episode SET netflix_video_id = NULL, netflix_title_ref = NULL, link_source = NULL"
            + " WHERE cumulative_number IN (5, 6)",
        Map.of());
    willAnswer(
            invocation -> {
              titleService.updateRuntime(
                  new UpdateRuntimeCommand(
                      titleId, fixtures.episodeId(titleId, 1), IntNode.valueOf(1_700), ACTOR));
              return frierenShow(38);
            })
        .given(tmdbTvClient)
        .fetchShow(eq(FRIEREN_TMDB), any());
    collectService.tmdbRefresh(new RefreshTmdbCommand(titleId, ACTOR));

    // 확장이 모은 목록에는 5화 ID가 있고 6화에 넣은 81799906은 없다 — 화면은 그 링크를 몰라 답도 싣지 않았다.
    beforeFirstLock(
        () -> {
          fixtures.setLink(titleId, 5, video(5), FRIEREN_NETFLIX);
          fixtures.setLink(titleId, 6, 81_799_906L, FRIEREN_NETFLIX);
        });
    fixtures.refresh(
        titleId, collected(netflix(FRIEREN_NETFLIX, "장송의 프리렌", videos(1, 38))), manualChecks());

    assertThat(fixtures.episodeRow(titleId, 1).get("runtime_sec")).isEqualTo(1_700);
    assertThat(fixtures.episodeRow(titleId, 5).get("link_source")).isEqualTo("MANUAL");
    assertThat(fixtures.linkOf(titleId, 5)).isEqualTo(video(5));
    assertThat(fixtures.linkOf(titleId, 6)).as("답이 없는 직접 링크는 그대로").isEqualTo(81_799_906L);
    assertThat(fixtures.episodeRow(titleId, 6).get("gone_video_id")).isNull();
  }

  @Test
  @DisplayName("케이스 153 — 동시 다시 수집 둘은 차례로 병합되고 이력이 두 줄")
  void serializesConcurrentRefreshes() throws Exception {
    long titleId = fixtures.linkedFrieren();
    long before = auditCount();
    CyclicBarrier bothChecked = new CyclicBarrier(2);
    willAnswer(
            invocation -> {
              bothChecked.await(10, TimeUnit.SECONDS);
              return realAnswer(titleRepository).answer(invocation);
            })
        .given(titleRepository)
        .findByIdForUpdate(anyLong());

    List<Object> outcomes =
        values(
            threads.invokeAll(
                List.of(
                    outcome(() -> refreshNetflix(titleId)),
                    outcome(() -> refreshNetflix(titleId)))));

    assertThat(outcomes).allSatisfy(outcome -> assertThat(outcome).isEqualTo("ok"));
    assertThat(auditCount()).isEqualTo(before + 2);
  }

  @Test
  @DisplayName("케이스 154 — 수집과 올리기 사이에 작품이 삭제되면 다시 수집 404, 쓰기 없음")
  void deletedBeforeUpload() {
    long titleId = fixtures.linkedFrieren();
    beforeFirstLock(() -> delete(titleId));

    assertFails(
        () ->
            fixtures.refresh(
                titleId,
                collected(netflix(FRIEREN_NETFLIX, "장송의 프리렌", videos(2, 38))),
                manualChecks()),
        ErrorCode.COWATCH_TITLE_NOT_FOUND);

    assertThat(
            fixtures.count(
                "SELECT count(*) FROM cowatch_episode WHERE gone_video_id IS NOT NULL", Map.of()))
        .isZero();
  }

  @Test
  @DisplayName("케이스 155 — 수집과 올리기 사이에 넷플릭스 작품을 떼면 뗀 작품도 collected에 있어도 무시하고 링크를 되살리지 않는다")
  void detachedBeforeUpload() {
    long titleId = fixtures.createTitle(frierenShow(20));
    fixtures.attach(titleId, netflix(FRIEREN_NETFLIX, "1기", videos(1, 10)), "WIKIDATA");
    fixtures.attach(titleId, netflix(81_726_715L, "2기", videos(11, 20)), "MANUAL");
    beforeFirstLock(
        () -> titleService.detach(new DetachNetflixTitleCommand(titleId, 81_726_715L, ACTOR)));

    fixtures.refresh(
        titleId,
        collected(
            netflix(FRIEREN_NETFLIX, "1기", videos(1, 10)),
            netflix(81_726_715L, "2기", videos(11, 20))),
        manualChecks());

    assertThat(fixtures.linkOf(titleId, 11)).isNull();
    assertThat(fixtures.linkOf(titleId, 20)).isNull();
    assertThat(fixtures.linkOf(titleId, 1)).isEqualTo(video(1));
  }

  @Test
  @DisplayName(
      "케이스 155·76 — 수집과 올리기 사이에 붙은 작품을 전부 떼면 붙은 작품 없음과 같다: 200 빈 summary, 직전 실패·last*·다시 수집 이력 그대로")
  void allDetachedBeforeUpload() {
    long titleId = fixtures.linkedFrieren();
    fixtures.reportFailure(titleId, "netflix-unavailable", null, FRIEREN_NETFLIX);
    testClock().advance(Duration.ofMinutes(5));
    beforeFirstLock(
        () -> titleService.detach(new DetachNetflixTitleCommand(titleId, FRIEREN_NETFLIX, ACTOR)));
    long refreshes = auditCount(CowatchAuditActions.NETFLIX_REFRESH);

    NetflixCollectResult result =
        fixtures.refresh(
            titleId, collected(netflix(FRIEREN_NETFLIX, "장송의 프리렌", videos(1, 38))), manualChecks());

    assertThat(result.summary()).isEqualTo(NetflixCollectResult.Summary.empty());
    assertThat(result.netflixEpisodeTitles()).isEmpty();
    // 마지막 넷플릭스 작품 떼기가 상태 행 오류 칸을 비운다(SPEC-FDH-409-admin §5.4). 붙은 작품 없는 다시 수집은 그 행·작품 칸을 건드리지 않는다.
    assertThat(fixtures.ottStatusRow(titleId, "NETFLIX").get("last_error_code")).isNull();
    assertThat(fixtures.ottStatusRow(titleId, "NETFLIX").get("last_collected_at")).isNull();
    assertThat(result.result().ottStatus().getFirst().titleCount()).isZero();
    assertThat(result.result().lastCollectedAt()).isEqualTo(NOW);
    assertThat(fixtures.titleRow(titleId).get("last_error_code")).as("작품 칸은 TMDB만").isNull();
    assertThat(auditCount(CowatchAuditActions.NETFLIX_REFRESH)).isEqualTo(refreshes);
  }

  @Test
  @DisplayName("케이스 156 — 수집과 실패 보고 사이에 공개를 켜면 #23 뒤에도 공개는 그대로")
  void keepsPublicationOnReportedFailure() {
    long titleId = fixtures.linkedFrieren();
    beforeFirstLock(() -> publish(titleId));

    fixtures.reportFailure(titleId, "netflix-unavailable", null, FRIEREN_NETFLIX);

    assertThat(fixtures.titleRow(titleId).get("published")).isEqualTo(true);
    assertThat(fixtures.ottStatusRow(titleId, "NETFLIX").get("last_error_code"))
        .isEqualTo("netflix-unavailable");
  }

  // ─────────────────────────── 헬퍼 ───────────────────────────

  /**
   * 첫 작업이 작품 행을 잠근 채 잠시 멈춘 사이 둘째 작업이 같은 행을 기다리게 한다 — 잠금 순서가 곧 적용 순서다.
   *
   * @return 두 작업의 결과(값이나 예외), 시작 순
   */
  private List<Object> race(Callable<Object> first, Callable<Object> second) throws Exception {
    CountDownLatch firstLocked = new CountDownLatch(1);
    AtomicBoolean armed = new AtomicBoolean(true);
    willAnswer(
            invocation -> {
              Object locked = realAnswer(titleRepository).answer(invocation);
              if (armed.compareAndSet(true, false)) {
                firstLocked.countDown();
                Thread.sleep(400);
              }
              return locked;
            })
        .given(titleRepository)
        .findByIdForUpdate(anyLong());
    Future<Object> firstResult = threads.submit(outcome(first));
    firstLocked.await(10, TimeUnit.SECONDS);
    Future<Object> secondResult = threads.submit(outcome(second));
    return List.of(firstResult.get(20, TimeUnit.SECONDS), secondResult.get(20, TimeUnit.SECONDS));
  }

  /**
   * 흐름이 작품 행을 잠그기 직전에 다른 요청 하나를 끼워 넣는다 — 「수집과 올리기 사이」다. 그 요청은 다른 스레드에서 따로 커밋되고, 흐름은 그것이 끝난 뒤에 잠근다.
   */
  private void beforeFirstLock(Runnable interference) {
    AtomicBoolean armed = new AtomicBoolean(true);
    willAnswer(
            invocation -> {
              if (armed.compareAndSet(true, false)) {
                threads
                    .submit(
                        () -> {
                          interference.run();
                          return null;
                        })
                    .get(20, TimeUnit.SECONDS);
              }
              return realAnswer(titleRepository).answer(invocation);
            })
        .given(titleRepository)
        .findByIdForUpdate(anyLong());
  }

  /** 작업을 돌리고 결과 대신 예외도 값으로 돌려준다. */
  private static Callable<Object> outcome(Callable<Object> work) {
    return () -> {
      try {
        return work.call();
      } catch (CowatchException exception) {
        return exception;
      }
    };
  }

  private static List<Object> values(List<Future<Object>> futures) throws Exception {
    List<Object> values = new ArrayList<>();
    for (Future<Object> future : futures) {
      values.add(future.get(20, TimeUnit.SECONDS));
    }
    return values;
  }

  private Object create(long tmdbId) {
    return collectService
        .create(
            new CreateCowatchTitleCommand(JsonNodeFactory.instance.numberNode(tmdbId), null, ACTOR))
        .cowatchTitleId();
  }

  private Object createMovie(long tmdbId) {
    return collectService
        .create(
            new CreateCowatchTitleCommand(
                JsonNodeFactory.instance.numberNode(tmdbId),
                JsonNodeFactory.instance.stringNode("MOVIE"),
                ACTOR))
        .cowatchTitleId();
  }

  private Object attach(long titleId, ObjectNode collected) {
    fixtures.attach(titleId, collected, "WIKIDATA");
    return "ok";
  }

  private Object saveLink(long titleId, OurAnime anime, int ourAbsolute) {
    titleService.saveEpisodeLinks(
        new SaveEpisodeLinksCommand(
            titleId,
            anime.animeId(),
            List.of(new Link(fixtures.episodeId(titleId, 1), anime.episode(ourAbsolute))),
            ACTOR));
    return "ok";
  }

  private Object publish(long titleId) {
    titleService.changePublication(new ChangePublicationCommand(titleId, BooleanNode.TRUE, ACTOR));
    return "ok";
  }

  private Object delete(long titleId) {
    titleService.delete(new DeleteCowatchTitleCommand(titleId, ACTOR));
    return "ok";
  }

  /** 그 {@code action}의 이력 줄 수. */
  private long auditCount(String action) {
    return adminDb
        .sql("SELECT count(*) FROM admin_audit_log WHERE action = :action")
        .param("action", action)
        .query(Long.class)
        .single();
  }

  private Object refreshNetflix(long titleId) {
    fixtures.refresh(
        titleId, collected(netflix(FRIEREN_NETFLIX, "장송의 프리렌", videos(1, 38))), manualChecks());
    return "ok";
  }

  private static List<ShowEpisode> episodes(int count) {
    List<ShowEpisode> episodes = new ArrayList<>();
    for (int n = 1; n <= count; n++) {
      episodes.add(CowatchFixtures.episode(1, n, LocalDate.of(2024, 1, 1).plusWeeks(n - 1), 24));
    }
    return episodes;
  }
}
