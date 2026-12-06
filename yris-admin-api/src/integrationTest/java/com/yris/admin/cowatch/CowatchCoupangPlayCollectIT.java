package com.yris.admin.cowatch;

import static com.yris.admin.cowatch.CowatchFixtures.netflix;
import static com.yris.admin.cowatch.CowatchFixtures.ponyoMovie;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

import com.yris.admin.common.exception.ErrorCode;
import com.yris.admin.cowatch.dto.interdomain.command.AttachCoupangPlayTitlesCommand;
import com.yris.admin.cowatch.dto.interdomain.command.AttachTvingTitlesCommand;
import com.yris.admin.cowatch.dto.interdomain.command.ClearCoupangPlayLinkCommand;
import com.yris.admin.cowatch.dto.interdomain.command.DetachCoupangPlayTitleCommand;
import com.yris.admin.cowatch.dto.interdomain.command.RefreshCoupangPlayCommand;
import com.yris.admin.cowatch.dto.interdomain.command.ReportCoupangPlayRefreshFailureCommand;
import com.yris.admin.cowatch.dto.interdomain.command.SetCoupangPlayLinkCommand;
import com.yris.admin.cowatch.dto.interdomain.query.CoupangPlayPreviewQuery;
import com.yris.admin.cowatch.dto.interdomain.result.CoupangPlayCollectResult;
import com.yris.admin.cowatch.dto.interdomain.result.CoupangPlayPreviewResult;
import com.yris.admin.cowatch.dto.interdomain.result.CowatchTitleResult;
import com.yris.admin.cowatch.exception.CowatchException;
import com.yris.admin.cowatch.service.CowatchCoupangPlayService;
import com.yris.admin.cowatch.service.CowatchStatus;
import com.yris.admin.cowatch.service.TmdbTvClient.Show;
import com.yris.admin.cowatch.service.TmdbTvClient.ShowEpisode;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;
import java.util.stream.LongStream;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

/**
 * 쿠팡플레이 수집 흐름의 DB 위 동작(cowatch-extension#66, TVING 흐름 {@link CowatchTvingCollectIT}을 본뜸).
 *
 * <p>장면: 같이보기 작품 「주술회전」 1기 24화(통산 1~24)·2기 23화(통산 25~47). 쿠팡플레이 작품 「주술회전」은 2기 23화만 있다(11-17 실측 — 작품
 * UUID {@code 84b84af0-…}). 회차 UUID는 시험용으로 만든 소문자 UUID다.
 *
 * <p>서버는 쿠팡플레이를 부르지 않는다 — 어드민 확장이 모은 결과는 여기서 올리기 본문({@code collected})으로 만든다. DB의 OTT 값·영상 코드
 * CHECK는 형제 레포 cowatch-api의 V29가 넓힌다.
 */
class CowatchCoupangPlayCollectIT extends CowatchIntegrationTest {

  private static final JsonNodeFactory JSON = JsonNodeFactory.instance;
  private static final String EXT = "0.5.0";
  private static final long JJK_TMDB = 95_479L;
  private static final long JJK_NETFLIX = 81_234_500L;

  /** 주술회전(쿠팡플레이 작품 UUID, 11-17 실측). */
  private static final String JJK = "84b84af0-277f-4e7f-b936-11c5825c005d";

  /** 붙이지 않은 다른 쿠팡플레이 작품 — 나 혼자만 레벨업(더빙). */
  private static final String OTHER = "602b74d4-3bd4-4dc0-a2e0-853eeb856762";

  /** 쿠팡플레이 영화 — 원스(11-17 실측, 재생 UUID = 작품 UUID). */
  private static final String MOVIE = "8ac99db5-1159-433c-81a0-ed18944ca020";

  /** 다른 쿠팡플레이 영화 — 극장판 귀멸의 칼날: 무한성편 제1장(11-17 실측). */
  private static final String OTHER_MOVIE = "f741cb7f-ad1a-4b25-94bb-f9d4eb7bd7a1";

  @Autowired CowatchCoupangPlayService coupangPlayService;

  @Nested
  @DisplayName("미리보기·붙이기")
  class Attach {

    @Test
    @DisplayName("2기 1화(통산 25)부터 미리보기 — 짝 25~47, 남는 0, 빈 47, 쓰기 0")
    void previews() {
      long titleId = jujutsu();

      CoupangPlayPreviewResult preview =
          preview(titleId, title(collected(JJK, "주술회전", season2()), ep(titleId, 25)));

      assertThat(preview.emptyEpisodeCount()).isEqualTo(47);
      CoupangPlayPreviewResult.Title only = preview.titles().getFirst();
      assertThat(only.coupangPlayTitleId()).isEqualTo(JJK);
      assertThat(only.title()).isEqualTo("주술회전");
      assertThat(only.titleMismatch()).isFalse();
      assertThat(only.startCowatchEpisodeId()).isEqualTo(ep(titleId, 25));
      assertThat(pairs(only)).isEqualTo(expectedPairs(titleId, 25, season2()));
      assertThat(only.leftoverCount()).isZero();
      assertThat(coupangRows(titleId)).as("미리보기는 쓰지 않는다").isZero();
      assertThat(ottRows(titleId)).isEmpty();
    }

    @Test
    @DisplayName("제목이 없으면 「쿠팡플레이 <UUID>」, 다른 작품명이면 대조 경고")
    void labelsAndMismatch() {
      long titleId = jujutsu();

      CoupangPlayPreviewResult preview =
          preview(
              titleId,
              title(collected(JJK, null, season2()), null),
              title(collected(OTHER, "나 혼자만 레벨업", codes(0x100, 2)), null));

      assertThat(preview.titles().get(0).title()).isEqualTo("쿠팡플레이 " + JJK);
      assertThat(preview.titles().get(0).titleMismatch()).isFalse();
      assertThat(preview.titles().get(1).titleMismatch()).isTrue();
    }

    @Test
    @DisplayName("붙이기 — 링크 23(AUTO·길이), OTT 행(MANUAL·판 없음·묶음 없음·시작 저장), 이력 coupang_play_attach")
    void attaches() {
      long titleId = jujutsu();

      CoupangPlayCollectResult result =
          attach(titleId, title(collected(JJK, "주술회전", season2()), ep(titleId, 25)));

      assertThat(result.summary().linked()).isEqualTo(23);
      assertThat(result.coupangPlayEpisodeTitles()).hasSize(23);
      assertThat(coupangCodes(titleId)).isEqualTo(season2());
      Map<String, Object> first = link(titleId, 25);
      assertThat(first.get("link_source")).isEqualTo("AUTO");
      assertThat(first.get("runtime_sec")).isEqualTo(1440);
      assertThat(first.get("opening_start_sec")).isNull();

      Map<String, Object> row = ottRows(titleId).getFirst();
      assertThat(row.get("external_id")).isEqualTo(JJK);
      assertThat(row.get("found_by")).isEqualTo("MANUAL");
      assertThat(row.get("version")).isNull();
      assertThat(row.get("bundle_code")).isNull();
      assertThat(row.get("start_cowatch_episode_id")).isEqualTo(ep(titleId, 25));
      assertThat(row.get("attach_order")).isEqualTo(1);

      CowatchTitleResult.OttStatus status = ottStatus(result.result(), "COUPANG_PLAY");
      assertThat(status.titleCount()).isEqualTo(1);
      assertThat(status.linkCount()).isEqualTo(23);
      assertThat(status.missing()).as("1기 24화가 비었다").isTrue();
      assertThat(result.result().ottStatus())
          .extracting(CowatchTitleResult.OttStatus::provider)
          .containsExactly("NETFLIX", "TVING", "COUPANG_PLAY");

      List<String> audits = auditDetails("cowatch_title.coupang_play_attach");
      assertThat(audits).hasSize(1);
      assertThat(audits.getFirst())
          .contains("\"coupangPlayTitleId\": \"" + JJK + "\"")
          .contains("\"collector\": \"EXTENSION\"")
          .contains("\"extensionVersion\": \"" + EXT + "\"")
          .doesNotContain("주술회전");
    }

    @Test
    @DisplayName("이미 붙은 작품은 409 coupang-play-title-already-attached, 영화는 422 MOVIE, 대문자 UUID는 400")
    void rejects() {
      long titleId = jujutsu();
      attach(titleId, title(collected(JJK, null, season2()), ep(titleId, 25)));

      assertThatThrownBy(() -> attach(titleId, title(collected(JJK, null, season2()), null)))
          .isInstanceOfSatisfying(
              CowatchException.class,
              exception -> {
                assertThat(exception.getErrorCode())
                    .isEqualTo(ErrorCode.COUPANG_PLAY_TITLE_ALREADY_ATTACHED);
                assertThat(exception.getProperties()).containsEntry("coupangPlayTitleId", JJK);
              });

      long movie = fixtures.createMovie(ponyoMovie(100));
      ObjectNode body = title(collected(OTHER, null, codes(0x100, 1)), null);
      for (ThrowingCallable call :
          List.<ThrowingCallable>of(() -> preview(movie, body), () -> attach(movie, body))) {
        assertRejected(call, "MOVIE");
      }

      ObjectNode upper = title(collected(OTHER.toUpperCase(), null, codes(0x100, 1)), null);
      assertFails(() -> attach(titleId, upper), ErrorCode.INVALID_REQUEST);
    }

    @Test
    @DisplayName("넷플릭스·TVING·쿠팡플레이가 한 작품에 함께 붙고, 서로의 링크를 건드리지 않는다")
    void coexistsWithOtherOtts() {
      long titleId = jujutsu();
      fixtures.attach(titleId, netflix(JJK_NETFLIX, "주술회전", netflixVideos()), "WIKIDATA");
      fixtures
          .tvingService()
          .attach(
              new AttachTvingTitlesCommand(
                  titleId, JSON.arrayNode().add(tvingTitle()), "0.4.0", ACTOR));

      CoupangPlayCollectResult result =
          attach(titleId, title(collected(JJK, null, season2()), ep(titleId, 25)));

      assertThat(result.result().ottStatus())
          .extracting(
              CowatchTitleResult.OttStatus::provider, CowatchTitleResult.OttStatus::linkCount)
          .containsExactly(tuple("NETFLIX", 24L), tuple("TVING", 5L), tuple("COUPANG_PLAY", 23L));
      assertThat(linkOf(titleId, 1, "TVING").get("video_id")).isEqualTo("E004100001");
      assertThat(linkOf(titleId, 1, "NETFLIX")).isNotNull();
      assertThat(linkOf(titleId, 25, "COUPANG_PLAY").get("video_id")).isEqualTo(season2().get(0));
    }
  }

  @Nested
  @DisplayName("다시 수집·실패 보고")
  class Refresh {

    @Test
    @DisplayName("목록에서 빠진 회차는 사라짐, 길이는 목록 값으로 덮고, 상태 행 성공·이력 coupang_play_refresh")
    void refreshes() {
      long titleId = jujutsu();
      attach(titleId, title(collected(JJK, null, season2()), ep(titleId, 25)));

      List<String> fewer = new ArrayList<>(season2());
      String dropped = fewer.remove(22);
      ObjectNode collected = collected(JJK, null, fewer);
      ((ObjectNode) collected.get("episodes").get(0)).put("runtimeSec", 1500);
      testClock().setInstant(NOW.plusSeconds(60));

      CoupangPlayCollectResult result = refresh(titleId, collected);

      assertThat(result.summary().gone()).containsExactly(47);
      assertThat(link(titleId, 47).get("gone_video_id")).isEqualTo(dropped);
      assertThat(link(titleId, 25).get("runtime_sec")).isEqualTo(1500);
      CowatchTitleResult.OttStatus status = ottStatus(result.result(), "COUPANG_PLAY");
      assertThat(status.lastError()).isNull();
      assertThat(status.lastCollectedAt()).isEqualTo(NOW.plusSeconds(60));
      assertThat(auditDetails("cowatch_title.coupang_play_refresh")).hasSize(1);

      assertFails(
          () -> refresh(titleId, collected(OTHER, null, codes(0x100, 1))),
          ErrorCode.INVALID_REQUEST);
    }

    @Test
    @DisplayName("실패 보고 — 쿠팡플레이 상태 행에만 오류, 작품 상태 FAILED, 안 붙은 작품·틀린 코드는 400")
    void reportsFailure() {
      long titleId = jujutsu();
      attach(titleId, title(collected(JJK, null, season2()), ep(titleId, 25)));

      CowatchTitleResult result = report(titleId, "coupang-play-unavailable", null, JJK);

      CowatchTitleResult.OttStatus status = ottStatus(result, "COUPANG_PLAY");
      assertThat(status.lastError().code()).isEqualTo("coupang-play-unavailable");
      assertThat(status.lastError().stage()).isEqualTo("COUPANG_PLAY");
      assertThat(ottStatus(result, "TVING").lastError()).isNull();
      assertThat(result.status()).isEqualTo(CowatchStatus.FAILED);
      assertThat(
              cowatchDb
                  .sql(
                      "SELECT last_error_stage FROM cowatch_title_ott_status"
                          + " WHERE cowatch_title_id = :id AND provider = 'COUPANG_PLAY'")
                  .param("id", titleId)
                  .query(String.class)
                  .single())
          .isEqualTo("COUPANG_PLAY");

      assertFails(
          () -> report(titleId, "coupang-play-changed", null, OTHER), ErrorCode.INVALID_REQUEST);
      assertFails(() -> report(titleId, "tving-unavailable", null, JJK), ErrorCode.INVALID_REQUEST);
      assertFails(
          () -> report(jujutsu(1), "collect-timeout", null, null), ErrorCode.INVALID_REQUEST);
    }
  }

  @Nested
  @DisplayName("직접 넣기·떼기")
  class Links {

    @Test
    @DisplayName("빈 1기 1화에 직접 넣기(MANUAL·길이) → 떼기, 안 붙은 작품 회차는 422 OTHER_TITLE, 쓰이는 코드는 409")
    void setsAndClearsLink() {
      long titleId = jujutsu();
      attach(titleId, title(collected(JJK, null, season2()), ep(titleId, 25)));
      String manual = codes(0x200, 1).getFirst();

      setLink(titleId, 1, manual, JJK, 1420);

      Map<String, Object> link = link(titleId, 1);
      assertThat(link.get("video_id")).isEqualTo(manual);
      assertThat(link.get("link_source")).isEqualTo("MANUAL");
      assertThat(link.get("runtime_sec")).isEqualTo(1420);

      assertRejected(
          () -> setLink(titleId, 2, codes(0x201, 1).getFirst(), OTHER, null), "OTHER_TITLE");
      assertFails(
          () -> setLink(titleId, 2, season2().get(1), JJK, null),
          ErrorCode.COUPANG_PLAY_EPISODE_IN_USE);

      coupangPlayService.clearLink(new ClearCoupangPlayLinkCommand(titleId, ep(titleId, 1), ACTOR));
      assertThat(link(titleId, 1)).isNull();
    }

    @Test
    @DisplayName("붙은 작품이 없으면 직접 넣기는 422 NO_ATTACHED_TITLE")
    void requiresAttachedTitle() {
      long titleId = jujutsu();
      assertRejected(
          () -> setLink(titleId, 1, codes(0x200, 1).getFirst(), JJK, null), "NO_ATTACHED_TITLE");
    }

    @Test
    @DisplayName("떼기 — 그 작품 링크 행을 지우고 OTT 행 soft delete, 이력 coupang_play_detach, 안 붙음은 404")
    void detaches() {
      long titleId = jujutsu();
      attach(titleId, title(collected(JJK, null, season2()), ep(titleId, 25)));

      coupangPlayService.detach(new DetachCoupangPlayTitleCommand(titleId, JJK, ACTOR));

      assertThat(coupangRows(titleId)).isZero();
      assertThat(ottRows(titleId)).isEmpty();
      assertThat(auditDetails("cowatch_title.coupang_play_detach").getFirst())
          .contains("\"coupangPlayTitleId\": \"" + JJK + "\"");
      assertFails(
          () -> coupangPlayService.detach(new DetachCoupangPlayTitleCommand(titleId, JJK, ACTOR)),
          ErrorCode.COUPANG_PLAY_TITLE_NOT_ATTACHED);
    }
  }

  /**
   * 영화 직접 넣기(계약서 §14, TVING 영화 A54~A60 본뜸) — 영화는 쿠팡플레이 링크를 직접 넣기로만 잇는다. 재생 UUID가 작품 UUID와 같다. 작품 행은
   * 첫 직접 넣기가 만들고({@code MANUAL}), 링크를 지우면 함께 뗀다. 미리보기·붙이기는 지금처럼 422 {@code MOVIE}다.
   */
  @Nested
  @DisplayName("영화 직접 넣기")
  class MovieLink {

    @Test
    @DisplayName(
        "M1 — 영화 첫 직접 넣기(5100초): 쿠팡플레이 작품 행 생성(외부 ID = 영화 UUID, MANUAL, 판·시작 없음, 순서 1)·MANUAL 링크,"
            + " 이력 coupang_play_attach·link_set 두 줄. 경로 PUT도 같다")
    void createsTitleRowOnFirstLink() {
      long movie = fixtures.createMovie(ponyoMovie(100));
      long audits = auditCount();

      CowatchTitleResult result = setLink(movie, 1, MOVIE, MOVIE, 5100);

      List<Map<String, Object>> rows = ottRows(movie);
      assertThat(rows).hasSize(1);
      Map<String, Object> row = rows.getFirst();
      assertThat(row.get("external_id")).isEqualTo(MOVIE);
      assertThat(row.get("found_by")).isEqualTo("MANUAL");
      assertThat(row.get("version")).isNull();
      assertThat(row.get("attach_order")).isEqualTo(1);
      assertThat(row.get("bundle_code")).isNull();
      assertThat(row.get("start_cowatch_episode_id")).isNull();
      assertThat(row.get("title_mismatch")).isEqualTo(false);
      Map<String, Object> link = link(movie, 1);
      assertThat(link.get("video_id")).isEqualTo(MOVIE);
      assertThat(link.get("link_source")).isEqualTo("MANUAL");
      assertThat(link.get("ott_title_ref")).isEqualTo(row.get("id"));
      assertThat(link.get("runtime_sec")).isEqualTo(5100);
      assertThat(result.ottTitles())
          .filteredOn(title -> title.provider().equals("COUPANG_PLAY"))
          .singleElement()
          .satisfies(
              title -> {
                assertThat(title.titleId()).isEqualTo(MOVIE);
                assertThat(title.foundBy()).isEqualTo("MANUAL");
              });
      assertThat(auditCount()).isEqualTo(audits + 2);
      assertThat(auditDetails("cowatch_title.coupang_play_attach").getLast())
          .contains("\"coupangPlayTitleId\": \"" + MOVIE + "\"")
          .contains("\"linked\": 0")
          .contains("\"collector\": \"EXTENSION\"");
      assertThat(auditDetails("cowatch_title.link_set").getLast())
          .contains("\"provider\": \"COUPANG_PLAY\"")
          .contains("\"to\": {\"videoId\": \"" + MOVIE + "\", \"linkSource\": \"MANUAL\"}");

      long other = fixtures.createMovie(yourName());
      MvcTestResult put =
          mvc.put()
              .uri(
                  "/v1/cowatch-titles/"
                      + other
                      + "/episodes/"
                      + ep(other, 1)
                      + "/coupang-play-link")
              .session(session())
              .contentType(MediaType.APPLICATION_JSON)
              .content(
                  ("{\"videoId\":\"%s\",\"ownerCoupangPlayTitleId\":\"%s\",\"runtimeSec\":6420,"
                          + "\"extensionVersion\":\"%s\"}")
                      .formatted(OTHER_MOVIE, OTHER_MOVIE, EXT)
                      .getBytes(StandardCharsets.UTF_8))
              .exchange();
      assertThat(put).hasStatusOk();
      assertThat(link(other, 1).get("video_id")).isEqualTo(OTHER_MOVIE);
      assertThat(ottRows(other).getFirst().get("external_id")).isEqualTo(OTHER_MOVIE);
    }

    @Test
    @DisplayName("M2 — 영화에 owner null·owner ≠ videoId는 400, 행·링크·이력 0")
    void rejectsMovieShape() {
      long movie = fixtures.createMovie(ponyoMovie(100));
      long audits = auditCount();

      assertFails(() -> setLink(movie, 1, MOVIE, null, null), ErrorCode.INVALID_REQUEST);
      assertFails(() -> setLink(movie, 1, MOVIE, OTHER_MOVIE, null), ErrorCode.INVALID_REQUEST);

      assertThat(ottRows(movie)).isEmpty();
      assertThat(link(movie, 1)).isNull();
      assertThat(auditCount()).isEqualTo(audits);
    }

    @Test
    @DisplayName(
        "M3 — 같은 UUID 다시 넣기(7000초)는 200 무변경(길이 그대로, 이력 0), 다른 UUID는 422 OTHER_TITLE,"
            + " 다른 영화가 쓰는 UUID는 409이고 그 영화에 작품 행이 생기지 않는다")
    void reinsertsSameMovie() {
      long movie = fixtures.createMovie(ponyoMovie(100));
      setLink(movie, 1, MOVIE, MOVIE, 5100);
      long audits = auditCount();

      CowatchTitleResult same = setLink(movie, 1, MOVIE, MOVIE, 7000);

      assertThat(auditCount()).as("무변경은 이력 없음").isEqualTo(audits);
      assertThat(link(movie, 1).get("runtime_sec")).isEqualTo(5100);
      assertThat(same.episodes().getFirst().links())
          .filteredOn(link -> link.provider().equals("COUPANG_PLAY"))
          .singleElement()
          .satisfies(link -> assertThat(link.linkSource()).isEqualTo("MANUAL"));

      assertRejected(() -> setLink(movie, 1, OTHER_MOVIE, OTHER_MOVIE, null), "OTHER_TITLE");
      assertThat(ottRows(movie)).hasSize(1);
      assertThat(link(movie, 1).get("video_id")).isEqualTo(MOVIE);

      long other = fixtures.createMovie(yourName());
      long beforeOther = auditCount();
      assertFails(
          () -> setLink(other, 1, MOVIE, MOVIE, null), ErrorCode.COUPANG_PLAY_EPISODE_IN_USE);
      assertThat(ottRows(other)).isEmpty();
      assertThat(auditCount()).isEqualTo(beforeOther);
    }

    @Test
    @DisplayName(
        "M4 — 영화 링크 지우기는 링크 행을 지우고 쿠팡플레이 작품 행도 soft delete, 이력 link_clear·coupang_play_detach."
            + " 그 뒤 다른 UUID를 넣으면 새 행(순서 2), 빈 칸 지우기는 200 무변경")
    void clearingMovieLinkDetachesTitle() {
      long movie = fixtures.createMovie(ponyoMovie(100));
      setLink(movie, 1, MOVIE, MOVIE, 5100);
      long audits = auditCount();

      CowatchTitleResult cleared = clearLink(movie, 1);

      assertThat(link(movie, 1)).isNull();
      assertThat(ottRows(movie)).isEmpty();
      assertThat(deletedRows(movie, MOVIE)).isEqualTo(1);
      assertThat(cleared.ottTitles()).noneMatch(title -> title.provider().equals("COUPANG_PLAY"));
      assertThat(auditCount()).isEqualTo(audits + 2);
      assertThat(auditDetails("cowatch_title.link_clear").getLast())
          .contains("\"provider\": \"COUPANG_PLAY\"")
          .contains("\"videoId\": \"" + MOVIE + "\"");
      assertThat(auditDetails("cowatch_title.coupang_play_detach").getLast())
          .contains("\"coupangPlayTitleId\": \"" + MOVIE + "\"");

      setLink(movie, 1, OTHER_MOVIE, OTHER_MOVIE, null);
      assertThat(ottRows(movie))
          .singleElement()
          .satisfies(
              row -> {
                assertThat(row.get("external_id")).isEqualTo(OTHER_MOVIE);
                assertThat(row.get("attach_order")).isEqualTo(2);
              });

      clearLink(movie, 1);
      long afterClear = auditCount();
      clearLink(movie, 1);
      assertThat(auditCount()).isEqualTo(afterClear);
    }

    @Test
    @DisplayName("M5 — 영화 작품의 다시 수집·실패 보고는 직접 넣은 링크가 있어도 422 MOVIE, 링크·상태 행·이력 그대로")
    void rejectsMovieRefresh() {
      long movie = fixtures.createMovie(ponyoMovie(100));
      setLink(movie, 1, MOVIE, MOVIE, 5100);
      long audits = auditCount();

      assertRejected(() -> refresh(movie, collected(MOVIE, null, codes(0x300, 1))), "MOVIE");
      assertRejected(() -> report(movie, "collect-timeout", null, null), "MOVIE");
      assertRejected(() -> report(movie, "coupang-play-unavailable", null, MOVIE), "MOVIE");

      assertThat(link(movie, 1).get("video_id")).isEqualTo(MOVIE);
      assertThat(
              cowatchDb
                  .sql(
                      "SELECT count(*) FROM cowatch_title_ott_status WHERE cowatch_title_id = :id"
                          + " AND provider = 'COUPANG_PLAY'")
                  .param("id", movie)
                  .query(Long.class)
                  .single())
          .isZero();
      assertThat(auditCount()).isEqualTo(audits);
    }

    @Test
    @DisplayName(
        "M6 — 영화 떼기 경로 영화 UUID는 링크·행을 지우고 이력 coupang_play_detach manualCount 1, 안 붙은 UUID는 404")
    void detachesMovie() {
      long movie = fixtures.createMovie(ponyoMovie(100));
      setLink(movie, 1, MOVIE, MOVIE, 5100);

      assertFails(
          () ->
              coupangPlayService.detach(
                  new DetachCoupangPlayTitleCommand(movie, OTHER_MOVIE, ACTOR)),
          ErrorCode.COUPANG_PLAY_TITLE_NOT_ATTACHED);
      coupangPlayService.detach(new DetachCoupangPlayTitleCommand(movie, MOVIE, ACTOR));

      assertThat(link(movie, 1)).isNull();
      assertThat(ottRows(movie)).isEmpty();
      assertThat(auditDetails("cowatch_title.coupang_play_detach").getLast())
          .contains("\"coupangPlayTitleId\": \"" + MOVIE + "\"")
          .contains("\"manualCount\": 1")
          .contains("\"autoCount\": 0");
    }

    /** 두 번째 영화 — 너의 이름은.(TMDB 372058), 107분. */
    private Show yourName() {
      return new Show(
          372_058L,
          "너의 이름은.",
          "Your Name.",
          "君の名は。",
          "ja",
          List.of(new ShowEpisode(1, 1, "너의 이름은.", "Your Name.", LocalDate.of(2016, 8, 26), 107)),
          0);
    }
  }

  @Nested
  @DisplayName("HTTP 표면")
  class Http {

    @Test
    @DisplayName(
        "POST coupang-play-titles JSON은 200·coupangPlayEpisodeTitles, text/plain은 415, 대문자 경로 떼기는 400, 링크 떼기 200")
    void routes() {
      long titleId = jujutsu();
      ObjectNode request = JSON.objectNode();
      request.set("titles", JSON.arrayNode().add(title(collected(JJK, null, season2()), null)));
      request.put("extensionVersion", EXT);

      MvcTestResult attached =
          mvc.post()
              .uri("/v1/cowatch-titles/" + titleId + "/coupang-play-titles")
              .session(session())
              .contentType(MediaType.APPLICATION_JSON)
              .content(request.toString().getBytes(StandardCharsets.UTF_8))
              .exchange();
      MvcTestResult plain =
          mvc.post()
              .uri("/v1/cowatch-titles/" + titleId + "/coupang-play-previews")
              .session(session())
              .contentType(MediaType.TEXT_PLAIN)
              .content("{}".getBytes(StandardCharsets.UTF_8))
              .exchange();
      MvcTestResult upper =
          mvc.delete()
              .uri("/v1/cowatch-titles/" + titleId + "/coupang-play-titles/" + JJK.toUpperCase())
              .session(session())
              .exchange();
      MvcTestResult cleared =
          mvc.delete()
              .uri(
                  "/v1/cowatch-titles/"
                      + titleId
                      + "/episodes/"
                      + ep(titleId, 1)
                      + "/coupang-play-link")
              .session(session())
              .exchange();

      assertThat(attached).hasStatusOk();
      assertThat(attached)
          .bodyJson()
          .extractingPath("$.coupangPlayEpisodeTitles")
          .asArray()
          .hasSize(23);
      assertThat(attached).bodyJson().extractingPath("$.summary.linked").isEqualTo(23);
      assertThat(plain).hasStatus(HttpStatus.UNSUPPORTED_MEDIA_TYPE);
      assertThat(upper).hasStatus(HttpStatus.BAD_REQUEST);
      assertThat(cleared).hasStatusOk();
      assertThat(coupangRows(titleId)).as("시작 회차가 비어 통산 1~23에 끼웠고, 1화를 뗐다").isEqualTo(22);
    }
  }

  // ─────────────────────────── 장면 ───────────────────────────

  /** 주술회전 1기 24화(통산 1~24)·2기 23화(통산 25~47), 24분. */
  private static Show jujutsuShow(long tmdbId) {
    List<ShowEpisode> episodes = new ArrayList<>();
    for (int n = 1; n <= 24; n++) {
      episodes.add(CowatchFixtures.episode(1, n, LocalDate.of(2020, 10, 3).plusWeeks(n - 1), 24));
    }
    for (int n = 1; n <= 23; n++) {
      episodes.add(CowatchFixtures.episode(2, n, LocalDate.of(2023, 7, 6).plusWeeks(n - 1), 24));
    }
    return new Show(tmdbId, "주술회전", "Jujutsu Kaisen", "呪術廻戦", "ja", episodes, 0);
  }

  private long jujutsu() {
    return fixtures.createTitle(jujutsuShow(JJK_TMDB));
  }

  private long jujutsu(long tmdbOffset) {
    return fixtures.createTitle(jujutsuShow(JJK_TMDB + tmdbOffset));
  }

  private static List<Long> netflixVideos() {
    return LongStream.rangeClosed(1, 24).map(n -> 81_234_566L + n).boxed().toList();
  }

  /** TVING 회옥·옥절 5화(2기 1화부터) — 공존 장면용. */
  private static ObjectNode tvingTitle() {
    ObjectNode collected = JSON.objectNode();
    collected.put("tvingTitleId", "P001733984");
    collected.put("bundleCode", "T100003269");
    collected.putNull("title");
    ArrayNode episodes = collected.putArray("episodes");
    for (int n = 1; n <= 5; n++) {
      ObjectNode episode = episodes.addObject();
      episode.put("videoId", "E00410000%d".formatted(n));
      episode.put("number", n);
      episode.put("runtimeSec", 1436);
    }
    ObjectNode title = JSON.objectNode();
    title.set("collected", collected);
    title.put("version", "SUB");
    title.putNull("startCowatchEpisodeId");
    return title;
  }

  /** 2기 23화 회차 UUID — 앞 여덟 자리만 다른 시험용 소문자 UUID. */
  private static List<String> season2() {
    return codes(0x21d1ec6a, 23);
  }

  private static List<String> codes(int from, int count) {
    return IntStream.range(0, count)
        .mapToObj(index -> "%08x-7c50-402e-acda-8bf722bf65af".formatted(from + index))
        .toList();
  }

  // ─────────────────────────── 본문 ───────────────────────────

  /** 확장이 모은 쿠팡플레이 작품 하나 — 시즌 2, 화 1부터, 1440초. */
  private static ObjectNode collected(String coupangPlayTitleId, String title, List<String> codes) {
    ObjectNode collected = JSON.objectNode();
    collected.put("coupangPlayTitleId", coupangPlayTitleId);
    if (title == null) {
      collected.putNull("title");
    } else {
      collected.put("title", title);
    }
    ArrayNode episodes = collected.putArray("episodes");
    for (int index = 0; index < codes.size(); index++) {
      ObjectNode episode = episodes.addObject();
      episode.put("videoId", codes.get(index));
      episode.put("season", 2);
      episode.put("number", index + 1);
      episode.put("title", "%d화".formatted(index + 1));
      episode.put("runtimeSec", 1440);
    }
    return collected;
  }

  private static ObjectNode title(ObjectNode collected, Long start) {
    ObjectNode title = JSON.objectNode();
    title.set("collected", collected);
    if (start == null) {
      title.putNull("startCowatchEpisodeId");
    } else {
      title.put("startCowatchEpisodeId", start);
    }
    return title;
  }

  private static ArrayNode array(ObjectNode... nodes) {
    ArrayNode array = JSON.arrayNode();
    for (ObjectNode node : nodes) {
      array.add(node);
    }
    return array;
  }

  // ─────────────────────────── 흐름 ───────────────────────────

  private CoupangPlayPreviewResult preview(long titleId, ObjectNode... titles) {
    return coupangPlayService.preview(new CoupangPlayPreviewQuery(titleId, array(titles), EXT));
  }

  private CoupangPlayCollectResult attach(long titleId, ObjectNode... titles) {
    return coupangPlayService.attach(
        new AttachCoupangPlayTitlesCommand(titleId, array(titles), EXT, ACTOR));
  }

  private CoupangPlayCollectResult refresh(long titleId, ObjectNode... collected) {
    return coupangPlayService.refresh(
        new RefreshCoupangPlayCommand(titleId, array(collected), EXT, ACTOR));
  }

  private CowatchTitleResult report(long titleId, String code, String reason, String titleRef) {
    return coupangPlayService.reportRefreshFailure(
        new ReportCoupangPlayRefreshFailureCommand(
            titleId,
            code,
            reason,
            titleRef == null ? null : JSON.stringNode(titleRef),
            EXT,
            ACTOR));
  }

  private CowatchTitleResult setLink(
      long titleId, int cumulative, String code, String owner, Integer runtimeSec) {
    return coupangPlayService.setLink(
        new SetCoupangPlayLinkCommand(
            titleId,
            ep(titleId, cumulative),
            JSON.stringNode(code),
            owner == null ? JSON.nullNode() : JSON.stringNode(owner),
            runtimeSec == null ? JSON.nullNode() : JSON.numberNode(runtimeSec),
            EXT,
            ACTOR));
  }

  private CowatchTitleResult clearLink(long titleId, int cumulative) {
    return coupangPlayService.clearLink(
        new ClearCoupangPlayLinkCommand(titleId, ep(titleId, cumulative), ACTOR));
  }

  // ─────────────────────────── 읽기 ───────────────────────────

  private long ep(long titleId, int cumulative) {
    return fixtures.episodeId(titleId, cumulative);
  }

  private static CowatchTitleResult.OttStatus ottStatus(
      CowatchTitleResult result, String provider) {
    return result.ottStatus().stream()
        .filter(status -> status.provider().equals(provider))
        .findFirst()
        .orElseThrow();
  }

  private List<String> pairs(CoupangPlayPreviewResult.Title title) {
    return title.pairs().stream()
        .map(pair -> pair.cowatchEpisodeId() + ":" + pair.videoId())
        .toList();
  }

  private List<String> expectedPairs(long titleId, int from, List<String> codes) {
    return IntStream.range(0, codes.size())
        .mapToObj(index -> ep(titleId, from + index) + ":" + codes.get(index))
        .toList();
  }

  private Map<String, Object> link(long titleId, int cumulative) {
    return linkOf(titleId, cumulative, "COUPANG_PLAY");
  }

  private Map<String, Object> linkOf(long titleId, int cumulative, String provider) {
    return cowatchDb
        .sql(
            """
            SELECT l.* FROM cowatch_episode_link l JOIN cowatch_episode e ON e.id = l.cowatch_episode_id
             WHERE e.cowatch_title_id = :titleId AND e.cumulative_number = :number
               AND e.deleted_at IS NULL AND l.provider = :provider
            """)
        .param("titleId", titleId)
        .param("number", cumulative)
        .param("provider", provider)
        .query()
        .listOfRows()
        .stream()
        .findFirst()
        .orElse(null);
  }

  private long coupangRows(long titleId) {
    return cowatchDb
        .sql(
            """
            SELECT count(*) FROM cowatch_episode_link l JOIN cowatch_episode e ON e.id = l.cowatch_episode_id
             WHERE e.cowatch_title_id = :id AND l.provider = 'COUPANG_PLAY'
            """)
        .param("id", titleId)
        .query(Long.class)
        .single();
  }

  private List<String> coupangCodes(long titleId) {
    return cowatchDb
        .sql(
            """
            SELECT l.video_id FROM cowatch_episode_link l JOIN cowatch_episode e
              ON e.id = l.cowatch_episode_id
             WHERE e.cowatch_title_id = :id AND e.deleted_at IS NULL
               AND l.provider = 'COUPANG_PLAY' AND l.video_id IS NOT NULL
             ORDER BY e.cumulative_number
            """)
        .param("id", titleId)
        .query(String.class)
        .list();
  }

  private List<Map<String, Object>> ottRows(long titleId) {
    return cowatchDb
        .sql(
            "SELECT * FROM cowatch_ott_title WHERE cowatch_title_id = :id"
                + " AND provider = 'COUPANG_PLAY' AND deleted_at IS NULL ORDER BY attach_order")
        .param("id", titleId)
        .query()
        .listOfRows();
  }

  private long deletedRows(long titleId, String externalId) {
    return cowatchDb
        .sql(
            "SELECT count(*) FROM cowatch_ott_title WHERE cowatch_title_id = :id"
                + " AND provider = 'COUPANG_PLAY' AND external_id = :externalId"
                + " AND deleted_at IS NOT NULL")
        .param("id", titleId)
        .param("externalId", externalId)
        .query(Long.class)
        .single();
  }

  private List<String> auditDetails(String action) {
    return adminDb
        .sql("SELECT detail::text FROM admin_audit_log WHERE action = :action ORDER BY id")
        .param("action", action)
        .query(String.class)
        .list();
  }

  private static void assertFails(ThrowingCallable call, ErrorCode code) {
    assertThatThrownBy(call)
        .isInstanceOfSatisfying(
            CowatchException.class,
            exception -> assertThat(exception.getErrorCode()).isEqualTo(code));
  }

  private static void assertRejected(ThrowingCallable call, String reason) {
    assertThatThrownBy(call)
        .isInstanceOfSatisfying(
            CowatchException.class,
            exception -> {
              assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.COUPANG_PLAY_INPUT_REJECTED);
              assertThat(exception.getProperties()).containsEntry("reason", reason);
            });
  }
}
