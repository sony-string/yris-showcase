package com.yris.admin.cowatch;

import static com.yris.admin.cowatch.CowatchFixtures.netflix;
import static com.yris.admin.cowatch.CowatchFixtures.ponyoMovie;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.BDDMockito.willAnswer;

import com.yris.admin.common.exception.ErrorCode;
import com.yris.admin.cowatch.dto.interdomain.command.AddEpisodeCommand;
import com.yris.admin.cowatch.dto.interdomain.command.AttachTvingTitlesCommand;
import com.yris.admin.cowatch.dto.interdomain.command.ChangePublicationCommand;
import com.yris.admin.cowatch.dto.interdomain.command.ClearNetflixLinkCommand;
import com.yris.admin.cowatch.dto.interdomain.command.ClearTvingLinkCommand;
import com.yris.admin.cowatch.dto.interdomain.command.DeleteCowatchTitleCommand;
import com.yris.admin.cowatch.dto.interdomain.command.DeleteEpisodeCommand;
import com.yris.admin.cowatch.dto.interdomain.command.DetachNetflixTitleCommand;
import com.yris.admin.cowatch.dto.interdomain.command.DetachTvingTitleCommand;
import com.yris.admin.cowatch.dto.interdomain.command.RefreshTmdbCommand;
import com.yris.admin.cowatch.dto.interdomain.command.RefreshTvingCommand;
import com.yris.admin.cowatch.dto.interdomain.command.ReportTvingRefreshFailureCommand;
import com.yris.admin.cowatch.dto.interdomain.command.SetTvingLinkCommand;
import com.yris.admin.cowatch.dto.interdomain.query.CowatchHistoryQuery;
import com.yris.admin.cowatch.dto.interdomain.query.TvingPreviewQuery;
import com.yris.admin.cowatch.dto.interdomain.result.CowatchTitleResult;
import com.yris.admin.cowatch.dto.interdomain.result.PublicationResult;
import com.yris.admin.cowatch.dto.interdomain.result.TvingCollectResult;
import com.yris.admin.cowatch.dto.interdomain.result.TvingPreviewResult;
import com.yris.admin.cowatch.exception.CowatchException;
import com.yris.admin.cowatch.service.TmdbTvClient.Show;
import com.yris.admin.cowatch.service.TmdbTvClient.ShowEpisode;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.IntStream;
import java.util.stream.LongStream;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

/**
 * TVING 수집 흐름의 DB 위 동작(SPEC-FDH-409-admin §4 api통 케이스). 시험 장면은 §4 머리의 값을 쓴다 — 같이보기 작품 「주술회전」 1기
 * 24화(통산 1~24)·2기 23화(통산 25~47), 넷플릭스 작품 81234500(1기 n화 = 81234566+n), TVING 묶음 T100003269.
 *
 * <p>서버는 TVING을 부르지 않는다 — 어드민 확장이 모은 결과는 여기서 올리기 본문({@code collected})으로 만든다. 회차 ID는 통산 번호로
 * 짚는다(SPEC의 4127~4174는 통산 1~47이다).
 */
class CowatchTvingCollectIT extends CowatchIntegrationTest {

  private static final JsonNodeFactory JSON = JsonNodeFactory.instance;
  private static final String EXT = "0.4.0";
  private static final long JJK_TMDB = 95_479L;
  private static final long JJK_NETFLIX = 81_234_500L;

  private static final String S1 = "P001336142";
  private static final String HOEOK = "P001733984";
  private static final String SHIBUYA = "P001743574";
  private static final String S3 = "P001781419";
  private static final String DUB_TITLE = "P009999001";

  /** TVING 영화 코드(SD-40) — 작품 코드이자 재생 코드. probe 실측 값. */
  private static final String MOVIE = "M000369589";

  private static final String OTHER_MOVIE = "M000369590";

  /** 짧은 옛 영화 코드(화산고) — 영화 코드는 M + 1~9자리다. */
  private static final String SHORT_MOVIE = "M38433";

  private final ExecutorService threads = Executors.newFixedThreadPool(2);

  @AfterEach
  void stopThreads() throws InterruptedException {
    threads.shutdownNow();
    threads.awaitTermination(10, TimeUnit.SECONDS);
  }

  @Test
  @DisplayName("A1 — GET tving-config는 설정 api-key·fixed-params 그대로 {apiKey: k1, fixedParams: 네 칸}")
  void servesTvingConfig() {
    MvcTestResult result =
        mvc.get().uri("/v1/cowatch-titles/tving-config").session(session()).exchange();

    assertThat(result).hasStatusOk();
    assertThat(result)
        .bodyJson()
        .isStrictlyEqualTo(
            "{\"apiKey\":\"k1\",\"fixedParams\":{\"param1\":\"S01\",\"param2\":\"N01\","
                + "\"param3\":\"O01\",\"param4\":\"T01\"}}");
  }

  @Nested
  @DisplayName("미리보기·붙이기")
  class Attach {

    @Test
    @DisplayName(
        "A3 — 넷플릭스 1기만 붙음, 회옥·옥절(start 2기 1화)+시부야(null) 미리보기: 짝 25~29·30~47, 남는 0, 빈 47, 쓰기 0")
    void previewsSeveralTitles() {
      long titleId = jujutsuWithNetflix();

      TvingPreviewResult preview =
          preview(
              titleId,
              title(collected(HOEOK, "주술회전 2기 : 회옥 · 옥절", hoeok()), "SUB", ep(titleId, 25)),
              title(collected(SHIBUYA, "주술회전 2기 : 시부야 사변", shibuya(18)), "SUB", null));

      assertThat(preview.emptyEpisodeCount()).isEqualTo(47);
      TvingPreviewResult.Title first = preview.titles().get(0);
      assertThat(first.startCowatchEpisodeId()).isEqualTo(ep(titleId, 25));
      assertThat(pairs(titleId, first)).isEqualTo(expectedPairs(titleId, 25, hoeok()));
      assertThat(first.leftoverCount()).isZero();
      TvingPreviewResult.Title second = preview.titles().get(1);
      assertThat(second.startCowatchEpisodeId()).isEqualTo(ep(titleId, 30));
      assertThat(pairs(titleId, second)).isEqualTo(expectedPairs(titleId, 30, shibuya(18)));
      assertThat(second.leftoverCount()).isZero();
      assertThat(tvingRows(titleId)).as("미리보기는 쓰지 않는다").isZero();
      assertThat(ottRows(titleId, "TVING")).isEmpty();
    }

    @Test
    @DisplayName(
        "A4 — 같은 본문으로 붙이기: 링크 23(AUTO), OTT 행 2(순서 1·2, start 저장값, SUB, 묶음, SEARCH), linked 23, 이력 2줄(회옥 먼저)")
    void attachesSeveralTitles() {
      long titleId = jujutsuWithNetflix();

      TvingCollectResult result = attachA4(titleId);

      assertThat(result.summary().linked()).isEqualTo(23);
      assertThat(tvingRows(titleId)).isEqualTo(23);
      assertThat(
              count(
                  """
                  SELECT count(*) FROM cowatch_episode_link l JOIN cowatch_episode e
                    ON e.id = l.cowatch_episode_id
                   WHERE e.cowatch_title_id = :id AND l.provider = 'TVING' AND l.link_source = 'AUTO'
                  """,
                  titleId))
          .isEqualTo(23);
      List<Map<String, Object>> rows = ottRows(titleId, "TVING");
      assertThat(rows).extracting(row -> row.get("external_id")).containsExactly(HOEOK, SHIBUYA);
      assertThat(rows).extracting(row -> row.get("attach_order")).containsExactly(1, 2);
      assertThat(rows)
          .extracting(row -> row.get("start_cowatch_episode_id"))
          .containsExactly(ep(titleId, 25), null);
      assertThat(rows).extracting(row -> row.get("version")).containsOnly("SUB");
      assertThat(rows).extracting(row -> row.get("bundle_code")).containsOnly("T100003269");
      assertThat(rows).extracting(row -> row.get("found_by")).containsOnly("SEARCH");
      List<String> audits = auditDetails("cowatch_title.tving_attach");
      assertThat(audits).hasSize(2);
      assertThat(audits.get(0))
          .contains("\"tvingTitleId\": \"" + HOEOK + "\"")
          .contains("\"linked\": 5");
      assertThat(audits.get(1))
          .contains("\"tvingTitleId\": \"" + SHIBUYA + "\"")
          .contains("\"collector\": \"EXTENSION\"");
      assertThat(audits.get(1))
          .contains("\"startCowatchEpisodeId\": null")
          .contains("\"extensionVersion\": \"0.4.0\"");
      CowatchTitleResult.OttTitle hoeok = result.result().ottTitles().get(1);
      assertThat(hoeok.provider()).isEqualTo("TVING");
      assertThat(hoeok.titleId()).isEqualTo(HOEOK);
      assertThat(hoeok.version()).isEqualTo("SUB");
      assertThat(hoeok.foundBy()).isEqualTo("SEARCH");
      assertThat(hoeok.startCowatchEpisodeId()).isEqualTo(ep(titleId, 25));
    }

    @Test
    @DisplayName(
        "A5·A7 — 1기 1화 1446초·오프닝[0,11]·요약 0~0 → 링크 1446·0·11·null·null, 회차 1,560 그대로, 길이 null은 null")
    void storesTvingMedia() {
      long titleId = jujutsu();
      ObjectNode collected = collected(S1, "주술회전", s1());
      ((ObjectNode) collected.get("episodes").get(1)).putNull("runtimeSec");

      CowatchTitleResult result = attach(titleId, title(collected, "SUB", null)).result();

      Map<String, Object> first = link(titleId, 1);
      assertThat(first.get("video_id")).isEqualTo("E003278306");
      assertThat(first.get("runtime_sec")).isEqualTo(1446);
      assertThat(first.get("opening_start_sec")).isEqualTo(0);
      assertThat(first.get("opening_end_sec")).isEqualTo(11);
      assertThat(first.get("recap_start_sec")).isNull();
      assertThat(first.get("recap_end_sec")).isNull();
      assertThat(fixtures.episodeRow(titleId, 1).get("runtime_sec")).isEqualTo(1560);
      assertThat(link(titleId, 2).get("runtime_sec")).isNull();
      CowatchTitleResult.Episode episode = result.episodes().get(0);
      assertThat(episode.links())
          .singleElement()
          .satisfies(
              link -> {
                assertThat(link.provider()).isEqualTo("TVING");
                assertThat(link.runtimeSec()).isEqualTo(1446);
                assertThat(link.titleId()).isEqualTo(S1);
                assertThat(link.linkSource()).isEqualTo("AUTO");
              });
      assertThat(result.episodes().get(1).links().getFirst().runtimeSec()).isNull();
    }

    @Test
    @DisplayName("A8 — 1기 start 5화 → 5~28, 회옥 start 2기 1화 → 29~33, 시부야 null → 34~47 14칸·남는 4")
    void startCursorOverflow() {
      long titleId = jujutsu();

      attach(titleId, title(collected(S1, "주술회전", s1()), "SUB", ep(titleId, 5)));
      attach(titleId, title(collected(HOEOK, null, hoeok()), "SUB", ep(titleId, 25)));
      TvingCollectResult shibuya =
          attach(titleId, title(collected(SHIBUYA, null, shibuya(18)), "SUB", null));

      assertThat(link(titleId, 5).get("video_id")).isEqualTo("E003278306");
      assertThat(link(titleId, 28).get("video_id")).isEqualTo(s1().getLast());
      assertThat(link(titleId, 4)).isNull();
      assertThat(link(titleId, 29).get("video_id")).isEqualTo("E004100001");
      assertThat(link(titleId, 33).get("video_id")).isEqualTo("E004100005");
      assertThat(link(titleId, 34).get("video_id")).isEqualTo("E004200001");
      assertThat(link(titleId, 47).get("video_id")).isEqualTo("E004200014");
      assertThat(shibuya.summary().leftover()).isEqualTo(4);
      assertThat(shibuya.result().ottTitles().getLast().leftoverVideoIds())
          .containsExactly("E004200015", "E004200016", "E004200017", "E004200018");
    }

    @Test
    @DisplayName("A9 — 3기(start null) 남는 12 → TMDB가 3기 12화를 더하면 다시 수집이 48~59에 끼우고 1기 칸은 빈 채")
    void recomputesCursorOnRefresh() {
      long titleId = jujutsu();
      attachA4(titleId);
      TvingCollectResult third = attach(titleId, title(collected(S3, null, s3()), "SUB", null));
      assertThat(third.summary().leftover()).isEqualTo(12);

      fixtures.stubShow(jujutsuShow(12));
      collectService.tmdbRefresh(new RefreshTmdbCommand(titleId, ACTOR));
      refresh(
          titleId,
          collected(HOEOK, null, hoeok()),
          collected(SHIBUYA, null, shibuya(18)),
          collected(S3, null, s3()));

      assertThat(link(titleId, 48).get("video_id")).isEqualTo("E004300001");
      assertThat(link(titleId, 59).get("video_id")).isEqualTo("E004300012");
      assertThat(IntStream.rangeClosed(1, 24).mapToObj(n -> link(titleId, n))).containsOnlyNulls();
    }

    @Test
    @DisplayName("A12 — 시부야 목록이 19화로 오면 1~18화 제자리, 19화는 빈 회차가 없어 남는 1")
    void anchorsAlreadyLinked() {
      long titleId = jujutsu();
      attachA4(titleId);

      TvingCollectResult result =
          refresh(titleId, collected(HOEOK, null, hoeok()), collected(SHIBUYA, null, shibuya(19)));

      assertThat(result.summary().leftover()).isEqualTo(1);
      assertThat(result.summary().linked()).isZero();
      assertThat(link(titleId, 30).get("video_id")).isEqualTo("E004200001");
      assertThat(link(titleId, 47).get("video_id")).isEqualTo("E004200018");
    }

    @Test
    @DisplayName(
        "A13 — SUB가 붙은 작품에 DUB 미리보기·붙이기는 둘 다 409 tving-version-conflict(version SUB), 쓰기·이력 0")
    void rejectsOtherVersion() {
      long titleId = jujutsu();
      attachA4(titleId);
      long audits = auditCount();
      ObjectNode dub = title(collected(DUB_TITLE, null, codes("E00500000%d", 1, 3)), "DUB", null);

      for (ThrowingCallable call :
          List.<ThrowingCallable>of(() -> preview(titleId, dub), () -> attach(titleId, dub))) {
        assertThatThrownBy(call)
            .isInstanceOfSatisfying(
                CowatchException.class,
                exception -> {
                  assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.TVING_VERSION_CONFLICT);
                  assertThat(exception.getProperties()).containsEntry("version", "SUB");
                });
      }
      assertThat(ottRows(titleId, "TVING")).hasSize(2);
      assertThat(auditCount()).isEqualTo(audits);
    }

    @Test
    @DisplayName("A15 — 검사 뒤 잠그기 전에 다른 요청이 SUB를 붙이면 DUB 요청은 잠근 뒤 409 tving-version-conflict, 판 하나")
    void rechecksVersionAfterLock() {
      long titleId = jujutsu();
      beforeFirstLock(() -> attach(titleId, title(collected(HOEOK, null, hoeok()), "SUB", null)));

      assertFails(
          () ->
              attach(
                  titleId,
                  title(collected(DUB_TITLE, null, codes("E00500000%d", 1, 3)), "DUB", null)),
          ErrorCode.TVING_VERSION_CONFLICT);
      assertThat(ottRows(titleId, "TVING"))
          .extracting(row -> row.get("version"))
          .containsExactly("SUB");
    }

    @Test
    @DisplayName("A16 — TVING 작품을 모두 떼면 다른 판(DUB)도 붙는다")
    void allowsOtherVersionAfterDetach() {
      long titleId = jujutsu();
      attach(titleId, title(collected(HOEOK, null, hoeok()), "SUB", null));
      detach(titleId, HOEOK);

      TvingCollectResult result =
          attach(
              titleId, title(collected(DUB_TITLE, null, codes("E00500000%d", 1, 3)), "DUB", null));

      assertThat(result.result().ottTitles())
          .extracting(CowatchTitleResult.OttTitle::version)
          .containsExactly("DUB");
    }

    @Test
    @DisplayName("A19 — 시작 회차가 다른 같이보기 작품의 회차·지운 직접 추가 회차면 400")
    void rejectsForeignStart() {
      long titleId = jujutsu();
      long other =
          fixtures.createTitle(
              CowatchFixtures.show(
                  1L,
                  "다른 작품",
                  List.of(CowatchFixtures.episode(1, 1, LocalDate.of(2024, 1, 1), 24))));
      long deleted = addAndDeleteEpisode(titleId);

      assertFails(
          () ->
              preview(
                  titleId,
                  title(collected(HOEOK, null, hoeok()), "SUB", fixtures.episodeId(other, 1))),
          ErrorCode.INVALID_REQUEST);
      assertFails(
          () -> attach(titleId, title(collected(HOEOK, null, hoeok()), "SUB", deleted)),
          ErrorCode.INVALID_REQUEST);
      assertThat(ottRows(titleId, "TVING")).isEmpty();
    }

    @Test
    @DisplayName("A20 — 영화 작품에 미리보기·붙이기는 422 tving-input-rejected MOVIE")
    void rejectsMovie() {
      long movie = fixtures.createMovie(ponyoMovie(100));
      ObjectNode body = title(collected(HOEOK, null, hoeok()), "SUB", null);

      for (ThrowingCallable call :
          List.<ThrowingCallable>of(() -> preview(movie, body), () -> attach(movie, body))) {
        assertThatThrownBy(call)
            .isInstanceOfSatisfying(
                CowatchException.class,
                exception -> {
                  assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.TVING_INPUT_REJECTED);
                  assertThat(exception.getProperties())
                      .containsEntry("reason", "MOVIE")
                      .containsEntry("tvingTitleId", null);
                });
      }
    }

    @Test
    @DisplayName(
        "A21 — 이미 붙은 1기를 다시 붙이면 409 tving-title-already-attached(tvingTitleId), 잠근 뒤 경합도 같다")
    void rejectsReattach() {
      long titleId = jujutsu();
      ObjectNode body = title(collected(S1, null, s1()), "SUB", null);
      attach(titleId, body);

      assertThatThrownBy(() -> attach(titleId, body))
          .isInstanceOfSatisfying(
              CowatchException.class,
              exception -> {
                assertThat(exception.getErrorCode())
                    .isEqualTo(ErrorCode.TVING_TITLE_ALREADY_ATTACHED);
                assertThat(exception.getProperties()).containsEntry("tvingTitleId", S1);
              });

      long raced = jujutsu(2L);
      ObjectNode hoeok = title(collected(HOEOK, null, hoeok()), "SUB", null);
      beforeFirstLock(() -> attach(raced, hoeok));
      assertFails(() -> attach(raced, hoeok), ErrorCode.TVING_TITLE_ALREADY_ATTACHED);
      assertThat(ottRows(raced, "TVING")).hasSize(1);
    }

    @Test
    @DisplayName("A22 — 다른 작품이 E003278306을 쓰면 inUseSkipped 1, 그 코드는 끼우지 않고 나머지 23개는 채운다")
    void skipsCodeUsedByOtherTitle() {
      long other =
          fixtures.createTitle(
              CowatchFixtures.show(
                  1L,
                  "작품 18",
                  List.of(CowatchFixtures.episode(1, 1, LocalDate.of(2024, 1, 1), 24))));
      attach(other, title(collected(S1, null, List.of("E003278306")), "SUB", null));
      long titleId = jujutsu();

      TvingCollectResult result = attach(titleId, title(collected(S1, null, s1()), "SUB", null));

      assertThat(result.summary().inUseSkipped()).isEqualTo(1);
      assertThat(result.summary().linked()).isEqualTo(23);
      assertThat(tvingCodes(titleId)).doesNotContain("E003278306").hasSize(23);
      assertThat(link(titleId, 24)).as("앞으로 당겨 채운 끝 칸이 빈다(넷플릭스와 같은 규칙)").isNull();
    }

    @Test
    @DisplayName("A23 — 붙이기 본문 2 MiB + 1바이트는 400 invalid-request 쓰기 0, text/plain은 415")
    void rejectsLargeOrNonJsonBody() {
      long titleId = jujutsu();
      byte[] large = new byte[2 * 1024 * 1024 + 1];
      java.util.Arrays.fill(large, (byte) ' ');

      MvcTestResult tooLarge =
          mvc.post()
              .uri("/v1/cowatch-titles/" + titleId + "/tving-titles")
              .session(session())
              .contentType(MediaType.APPLICATION_JSON)
              .content(large)
              .exchange();
      MvcTestResult plain =
          mvc.post()
              .uri("/v1/cowatch-titles/" + titleId + "/tving-titles")
              .session(session())
              .contentType(MediaType.TEXT_PLAIN)
              .content("{}".getBytes(StandardCharsets.UTF_8))
              .exchange();

      assertThat(tooLarge).hasStatus(HttpStatus.BAD_REQUEST);
      assertThat(tooLarge).bodyJson().extractingPath("$.type").isEqualTo("invalid-request");
      assertThat(plain).hasStatus(HttpStatus.UNSUPPORTED_MEDIA_TYPE);
      assertThat(ottRows(titleId, "TVING")).isEmpty();
    }

    @Test
    @DisplayName(
        "A24 — 제목 대조: 「주술회전 2기 : 회옥 · 옥절」 false·「원피스」 true·null false (TMDB 「주술회전」·「Jujutsu Kaisen」)")
    void comparesTitles() {
      long titleId = jujutsu();

      TvingPreviewResult preview =
          preview(
              titleId,
              title(collected(HOEOK, "주술회전 2기 : 회옥 · 옥절", hoeok()), "SUB", null),
              title(collected(SHIBUYA, "원피스", shibuya(2)), "SUB", null),
              title(collected(S3, null, s3()), "SUB", null));

      assertThat(preview.titles())
          .extracting(TvingPreviewResult.Title::titleMismatch)
          .containsExactly(false, true, false);
      assertThat(preview.titles().get(2).title()).isEqualTo("TVING " + S3);
    }
  }

  @Nested
  @DisplayName("다시 수집·실패 보고·상태")
  class Refresh {

    @Test
    @DisplayName("A25 — 시부야 목록이 17화까지면 47 사라짐(goneVideoId E004200018), 18화가 다시 오면 돌아옴")
    void marksGoneAndReturns() {
      long titleId = jujutsu();
      attachA4(titleId);

      TvingCollectResult gone =
          refresh(titleId, collected(HOEOK, null, hoeok()), collected(SHIBUYA, null, shibuya(17)));
      assertThat(gone.summary().gone()).containsExactly(47);
      assertThat(link(titleId, 47).get("video_id")).isNull();
      assertThat(link(titleId, 47).get("gone_video_id")).isEqualTo("E004200018");
      CowatchTitleResult.Link wire = gone.result().episodes().get(46).links().getFirst();
      assertThat(wire.goneVideoId()).isEqualTo("E004200018");
      assertThat(wire.linkSource()).isNull();

      TvingCollectResult back =
          refresh(titleId, collected(HOEOK, null, hoeok()), collected(SHIBUYA, null, shibuya(18)));
      assertThat(back.summary().returned()).containsExactly(47);
      assertThat(link(titleId, 47).get("video_id")).isEqualTo("E004200018");
    }

    @Test
    @DisplayName("A26 — 47에 직접 링크 E004200018(출처 시부야), 목록이 17화까지면 직접 링크도 사라짐")
    void manualLinkGoes() {
      long titleId = jujutsuA26();

      refresh(titleId, collected(HOEOK, null, hoeok()), collected(SHIBUYA, null, shibuya(17)));

      assertThat(link(titleId, 47).get("gone_video_id")).isEqualTo("E004200018");
      assertThat(link(titleId, 47).get("link_source")).isEqualTo("MANUAL");
    }

    @Test
    @DisplayName("A27 — 붙은 회옥이 목록에 없으면 400, 붙지 않은 3기는 무시하고 200, TVING 작품 0개면 200 빈 summary·쓰기·이력 0")
    void refreshConditions() {
      long titleId = jujutsu();
      attachA4(titleId);
      assertFails(
          () -> refresh(titleId, collected(SHIBUYA, null, shibuya(18))), ErrorCode.INVALID_REQUEST);

      TvingCollectResult ignored =
          refresh(
              titleId,
              collected(HOEOK, null, hoeok()),
              collected(SHIBUYA, null, shibuya(18)),
              collected(S3, null, s3()));
      assertThat(ignored.summary().linked()).isZero();
      assertThat(ottRows(titleId, "TVING")).hasSize(2);

      long bare = jujutsu(2L);
      long audits = auditCount();
      TvingCollectResult empty = refresh(bare, collected(HOEOK, null, hoeok()));
      assertThat(empty.summary().linked()).isZero();
      assertThat(empty.summary().gone()).isEmpty();
      assertThat(empty.tvingEpisodeTitles()).isEmpty();
      assertThat(fixtures.ottStatusRow(bare, "TVING")).isNull();
      assertThat(auditCount()).isEqualTo(audits);
    }

    @Test
    @DisplayName(
        "A28 — 넷플릭스 24·TVING 47: 넷플릭스 다시 수집은 TVING 링크·상태 행을, TVING 다시 수집은 넷플릭스 링크·옛 칸·상태 행을 그대로 둔다")
    void providersDoNotTouchEachOther() {
      long titleId = jujutsuWithNetflix();
      attachAllTving(titleId);
      List<String> tvingBefore = tvingCodes(titleId);

      fixtures.refresh(
          titleId, CowatchFixtures.collected(netflixS1()), CowatchFixtures.manualChecks());
      assertThat(tvingCodes(titleId)).isEqualTo(tvingBefore);
      assertThat(fixtures.ottStatusRow(titleId, "TVING")).isNull();
      Map<String, Object> netflixStatus = fixtures.ottStatusRow(titleId, "NETFLIX");
      List<Object> legacyBefore = legacyColumns(titleId);
      List<String> netflixBefore = netflixCodes(titleId);

      testClock().advance(java.time.Duration.ofMinutes(5));
      refreshAllTving(titleId);

      assertThat(netflixCodes(titleId)).isEqualTo(netflixBefore).hasSize(24);
      assertThat(legacyColumns(titleId)).isEqualTo(legacyBefore);
      assertThat(fixtures.ottStatusRow(titleId, "NETFLIX")).isEqualTo(netflixStatus);
      assertThat(fixtures.ottStatusRow(titleId, "TVING").get("last_collected_at")).isNotNull();
    }

    @Test
    @DisplayName(
        "A29 — 넷플릭스 실패 보고 뒤 TVING 다시 수집 성공: NETFLIX 행 오류 그대로, TVING 행 오류 null·성공 시각, status FAILED")
    void tvingSuccessKeepsNetflixFailure() {
      long titleId = jujutsuWithNetflix();
      attachAllTving(titleId);
      fixtures.reportFailure(titleId, "netflix-changed", null, JJK_NETFLIX);
      Map<String, Object> netflixRow = fixtures.ottStatusRow(titleId, "NETFLIX");

      testClock().advance(java.time.Duration.ofMinutes(5));
      CowatchTitleResult result = refreshAllTving(titleId).result();

      assertThat(fixtures.ottStatusRow(titleId, "NETFLIX").get("last_error_code"))
          .isEqualTo("netflix-changed");
      assertThat(fixtures.ottStatusRow(titleId, "NETFLIX").get("last_error_at"))
          .isEqualTo(netflixRow.get("last_error_at"));
      Map<String, Object> tving = fixtures.ottStatusRow(titleId, "TVING");
      assertThat(tving.get("last_error_code")).isNull();
      assertThat(tving.get("last_collected_at")).isNotNull();
      assertThat(result.status()).isEqualTo("FAILED");
    }

    @Test
    @DisplayName(
        "A30 — 넷플릭스 24, TVING 47: ottStatus NETFLIX {1, 24, true}, TVING {1, 47, false}, INCOMPLETE, 목록 항목 같은 값")
    void countsPerProvider() {
      long titleId = jujutsuWithNetflix();
      List<String> all = new ArrayList<>(s1());
      all.addAll(codes("E0034000%02d", 25, 47));
      attach(titleId, title(collected(S1, null, all), "SUB", null));

      CowatchTitleResult detail = titleService.detail(titleId);
      assertThat(detail.ottStatus())
          .extracting(
              s -> s.provider() + ":" + s.titleCount() + ":" + s.linkCount() + ":" + s.missing())
          .containsExactly("NETFLIX:1:24:true", "TVING:1:47:false", "COUPANG_PLAY:0:0:false");
      assertThat(detail.status()).isEqualTo("INCOMPLETE");
      var listed =
          titleService
              .list(
                  new com.yris.admin.cowatch.dto.interdomain.query.CowatchTitlePageQuery(
                      null, null, null, null, null))
              .items()
              .getFirst();
      assertThat(listed.ottStatus()).isEqualTo(detail.ottStatus());
      assertThat(listed.status()).isEqualTo("INCOMPLETE");
      assertThat(listed.linkCount()).as("옛 칸은 넷플릭스 뜻 그대로").isEqualTo(24);
    }

    @Test
    @DisplayName("A32 — TVING 실패 기록이 있는 작품에서 TVING 작품을 모두 떼면 TVING 행 오류 칸 null, status에서 빠짐")
    void lastDetachClearsError() {
      long titleId = jujutsu();
      attach(titleId, title(collected(HOEOK, null, hoeok()), "SUB", null));
      CowatchTitleResult failed = report(titleId, "tving-unavailable", null, HOEOK);
      assertThat(failed.status()).isEqualTo("FAILED");

      CowatchTitleResult result = detach(titleId, HOEOK);

      assertThat(fixtures.ottStatusRow(titleId, "TVING").get("last_error_code")).isNull();
      assertThat(fixtures.ottStatusRow(titleId, "TVING").get("last_error_at")).isNull();
      assertThat(result.status()).isEqualTo("INCOMPLETE");
    }

    @Test
    @DisplayName(
        "A33 — 실패 보고 tving-unavailable·NOT_FOUND는 TVING 행 오류·실패 줄, 사유 없음·안 붙은 3기·TVING 없음은 400")
    void reportsFailure() {
      long titleId = jujutsu();
      attachA4(titleId);

      CowatchTitleResult unavailable = report(titleId, "tving-unavailable", null, HOEOK);
      assertThat(unavailable.ottStatus().get(1).lastError().code()).isEqualTo("tving-unavailable");
      assertThat(unavailable.ottStatus().get(1).lastError().stage()).isEqualTo("TVING");
      assertThat(unavailable.lastError()).as("옛 lastError는 TMDB만").isNull();
      report(titleId, "tving-input-rejected", "NOT_FOUND", SHIBUYA);
      Map<String, Object> row = fixtures.ottStatusRow(titleId, "TVING");
      assertThat(row.get("last_error_code")).isEqualTo("tving-input-rejected");
      assertThat(row.get("last_error_message"))
          .isEqualTo("reported by admin extension: tving-input-rejected NOT_FOUND");
      List<String> failures = auditDetails("cowatch_title.tving_refresh");
      assertThat(failures).hasSize(2);
      assertThat(failures.get(1))
          .contains("\"outcome\": \"FAILED\"")
          .contains("\"stage\": \"TVING\"")
          .contains("\"reason\": \"NOT_FOUND\"")
          .contains("\"tvingTitleId\": \"" + SHIBUYA + "\"");

      assertFails(
          () -> report(titleId, "tving-input-rejected", null, HOEOK), ErrorCode.INVALID_REQUEST);
      assertFails(() -> report(titleId, "tving-unavailable", null, S3), ErrorCode.INVALID_REQUEST);
      long bare = jujutsu(2L);
      assertFails(() -> report(bare, "tving-unavailable", null, HOEOK), ErrorCode.INVALID_REQUEST);
    }

    @Test
    @DisplayName("A44 — TVING만 붙고 47 사라짐이면 ④ 47 GONE, 넷플릭스 링크 없이 TVING 링크 있는 25는 고를 수 있음")
    void unselectableByAttachedProviders() {
      long titleId = jujutsu();
      attachA4(titleId);
      refresh(titleId, collected(HOEOK, null, hoeok()), collected(SHIBUYA, null, shibuya(17)));

      PublicationResult published =
          titleService.changePublication(
              new ChangePublicationCommand(titleId, JSON.booleanNode(true), ACTOR));

      Map<Integer, String> reasons = new HashMap<>();
      published
          .unselectableEpisodes()
          .forEach(row -> reasons.put(row.cumulativeNumber(), row.reason()));
      assertThat(reasons)
          .containsEntry(47, "GONE")
          .containsEntry(1, "NO_LINK")
          .doesNotContainKey(25);
      assertThat(reasons).hasSize(25);
    }
  }

  @Nested
  @DisplayName("직접 넣기·떼기·지우기")
  class ManualAndDelete {

    @Test
    @DisplayName(
        "A34 — 빈 47에 E004200018(owner 시부야, 1440, [0,90]) → MANUAL·1440·0·90, 이력 link_set provider TVING")
    void setsManualLink() {
      long titleId = jujutsu();
      attach(titleId, title(collected(HOEOK, null, hoeok()), "SUB", ep(titleId, 25)));
      attach(titleId, title(collected(SHIBUYA, null, shibuya(17)), "SUB", null));

      setLink(titleId, 47, "E004200018", SHIBUYA, 1440, new int[] {0, 90});

      Map<String, Object> row = link(titleId, 47);
      assertThat(row.get("link_source")).isEqualTo("MANUAL");
      assertThat(row.get("runtime_sec")).isEqualTo(1440);
      assertThat(row.get("opening_start_sec")).isEqualTo(0);
      assertThat(row.get("opening_end_sec")).isEqualTo(90);
      String audit = auditDetails("cowatch_title.link_set").getLast();
      assertThat(audit)
          .contains("\"provider\": \"TVING\"")
          .contains("\"to\": {\"videoId\": \"E004200018\", \"linkSource\": \"MANUAL\"}")
          .contains("\"from\": {\"videoId\": null, \"linkSource\": null}")
          .contains("\"collector\": \"EXTENSION\"");
    }

    @Test
    @DisplayName(
        "A35 — TVING 없음 422 NO_ATTACHED_TITLE / 안 붙은 owner 422 OTHER_TITLE / 다른 칸 코드 409"
            + " / 자동 칸에 다른 코드 409 / 같은 직접 링크 200 무변경 / owner null 400")
    void rejectsManualLinkErrors() {
      long bare = jujutsu(2L);
      assertRejected(() -> setLink(bare, 1, "E004100001", HOEOK, null, null), "NO_ATTACHED_TITLE");

      long titleId = jujutsuA26();
      assertRejected(() -> setLink(titleId, 24, "E004300001", S3, null, null), "OTHER_TITLE");
      assertFails(
          () -> setLink(titleId, 47, "E004200001", SHIBUYA, null, null),
          ErrorCode.TVING_EPISODE_IN_USE);
      assertFails(
          () -> setLink(titleId, 30, "E004200099", SHIBUYA, null, null),
          ErrorCode.TVING_EPISODE_IN_USE);
      long audits = auditCount();
      CowatchTitleResult same = setLink(titleId, 47, "E004200018", SHIBUYA, 1500, null);
      assertThat(auditCount()).as("무변경은 이력 없음").isEqualTo(audits);
      assertThat(link(titleId, 47).get("runtime_sec")).isEqualTo(1440);
      assertThat(same.episodes().get(46).links().getFirst().linkSource()).isEqualTo("MANUAL");
      assertFails(
          () -> setLink(titleId, 46, "E004200099", null, null, null), ErrorCode.INVALID_REQUEST);
    }

    @Test
    @DisplayName("A36 — 47 링크 떼기는 행을 지우고 이력 link_clear, 빈 칸은 200 무변경")
    void clearsLink() {
      long titleId = jujutsuA26();

      tvingService().clearLink(new ClearTvingLinkCommand(titleId, ep(titleId, 47), ACTOR));
      long audits = auditCount();
      tvingService().clearLink(new ClearTvingLinkCommand(titleId, ep(titleId, 47), ACTOR));

      assertThat(link(titleId, 47)).isNull();
      assertThat(auditCount()).isEqualTo(audits);
      assertThat(auditDetails("cowatch_title.link_clear").getLast())
          .contains("\"provider\": \"TVING\"")
          .contains("\"videoId\": \"E004200018\"");
    }

    @Test
    @DisplayName(
        "A37 — 시부야 떼기: 출처 행 18 지움(자동 17·직접 1), OTT 행 soft delete, 이력 tving_detach, 넷플릭스·회옥 그대로 / 안 붙은 3기 404")
    void detachesTitle() {
      long titleId = jujutsuWithNetflix();
      attach(titleId, title(collected(HOEOK, null, hoeok()), "SUB", ep(titleId, 25)));
      attach(titleId, title(collected(SHIBUYA, null, shibuya(17)), "SUB", null));
      setLink(titleId, 47, "E004200018", SHIBUYA, 1440, null);

      detach(titleId, SHIBUYA);

      assertThat(tvingCodes(titleId)).containsExactlyElementsOf(hoeok());
      assertThat(netflixCodes(titleId)).hasSize(24);
      assertThat(
              count(
                  "SELECT count(*) FROM cowatch_ott_title WHERE cowatch_title_id = :id"
                      + " AND external_id = '"
                      + SHIBUYA
                      + "' AND deleted_at IS NOT NULL",
                  titleId))
          .isEqualTo(1);
      String audit = auditDetails("cowatch_title.tving_detach").getLast();
      assertThat(audit)
          .contains("\"autoCount\": 17")
          .contains("\"manualCount\": 1")
          .contains("\"tvingTitleId\": \"" + SHIBUYA + "\"")
          .contains("\"cleared\": [30, 31");
      assertFails(() -> detach(titleId, S3), ErrorCode.TVING_TITLE_NOT_ATTACHED);
      assertFails(() -> detach(titleId, "P1"), ErrorCode.INVALID_REQUEST);
    }

    @Test
    @DisplayName(
        "A38 — 작품 삭제는 두 OTT 링크 행을 지우고 OTT 행 soft delete, 직접 추가 회차 지우기는 그 링크 행을 지워 같은 코드를 다시 넣을 수 있다")
    void deletesLinkRows() {
      long titleId = jujutsuWithNetflix();
      attach(titleId, title(collected(S1, null, s1()), "SUB", null));
      CowatchTitleResult added =
          titleService
              .addEpisode(
                  new AddEpisodeCommand(
                      titleId,
                      JSON.numberNode(3),
                      JSON.numberNode(1),
                      JSON.numberNode(1440),
                      null,
                      null,
                      null,
                      ACTOR))
              .result();
      int addedNumber = added.episodes().getLast().cumulativeNumber();
      setLink(titleId, addedNumber, "E004300001", S1, null, null);
      titleService.deleteEpisode(
          new DeleteEpisodeCommand(titleId, added.episodes().getLast().cowatchEpisodeId(), ACTOR));
      assertThat(
              count(
                  "SELECT count(*) FROM cowatch_episode_link WHERE video_id = 'E004300001'",
                  titleId))
          .isZero();
      setLink(titleId, 30, "E004300001", S1, null, null);
      assertThat(link(titleId, 30).get("video_id")).isEqualTo("E004300001");

      titleService.delete(new DeleteCowatchTitleCommand(titleId, ACTOR));

      assertThat(
              count(
                  "SELECT count(*) FROM cowatch_episode_link l JOIN cowatch_episode e"
                      + " ON e.id = l.cowatch_episode_id WHERE e.cowatch_title_id = :id",
                  titleId))
          .isZero();
      assertThat(
              count(
                  "SELECT count(*) FROM cowatch_ott_title WHERE cowatch_title_id = :id"
                      + " AND deleted_at IS NULL",
                  titleId))
          .isZero();
      assertThat(auditDetails("cowatch_title.delete").getLast())
          .contains("\"linkCount\": 24")
          .contains("\"tvingLinkCount\": 25");
    }

    @Test
    @DisplayName(
        "A39 — 넷플릭스 붙이기·다시 수집·직접 넣기·떼기·작품 떼기는 새 표와 옛 칸·옛 표가 같은 값, 옛 표 ID = 새 행 ID, 조회는 새 표만")
    void writesNetflixTwice() {
      long titleId = jujutsuWithNetflix();
      assertLegacyMatches(titleId);
      long ottId = (Long) ottRows(titleId, "NETFLIX").getFirst().get("id");
      assertThat(
              count(
                  "SELECT count(*) FROM cowatch_netflix_title WHERE id = "
                      + ottId
                      + " AND cowatch_title_id = :id AND netflix_title_id = "
                      + JJK_NETFLIX,
                  titleId))
          .isEqualTo(1);

      List<Long> without3 = new ArrayList<>(netflixVideos());
      without3.remove(2);
      fixtures.refresh(
          titleId,
          CowatchFixtures.collected(netflix(JJK_NETFLIX, "주술회전", without3)),
          CowatchFixtures.manualChecks());
      assertLegacyMatches(titleId);
      assertThat(fixtures.episodeRow(titleId, 3).get("gone_video_id")).isEqualTo(81_234_569L);

      fixtures.setLink(titleId, 25, 81_234_599L, JJK_NETFLIX);
      assertLegacyMatches(titleId);
      titleService.clearLink(new ClearNetflixLinkCommand(titleId, ep(titleId, 25), ACTOR));
      assertLegacyMatches(titleId);

      // 옛 칸만 바꾼 행은 응답에 안 보인다 — 읽기는 새 표만 본다.
      cowatchDb
          .sql("UPDATE cowatch_episode SET link_source = 'MANUAL' WHERE id = :id")
          .param("id", ep(titleId, 1))
          .update();
      assertThat(titleService.detail(titleId).episodes().getFirst().linkSource()).isEqualTo("AUTO");
      cowatchDb
          .sql("UPDATE cowatch_episode SET link_source = 'AUTO' WHERE id = :id")
          .param("id", ep(titleId, 1))
          .update();

      titleService.detach(new DetachNetflixTitleCommand(titleId, JJK_NETFLIX, ACTOR));
      assertLegacyMatches(titleId);
      assertThat(
              count(
                  "SELECT count(*) FROM cowatch_netflix_title WHERE id = "
                      + ottId
                      + " AND deleted_at IS NOT NULL",
                  titleId))
          .isEqualTo(1);
    }
  }

  /**
   * 영화 직접 넣기(FDH-409 SD-40·SD-41) — 영화는 TVING 링크를 직접 넣기로만 잇는다. 작품 행은 첫 직접 넣기가 만들고({@code MANUAL}),
   * 링크를 지우면 함께 뗀다. 검색·묶음·붙이기·다시 수집은 지금처럼 422 {@code MOVIE}다(A20).
   */
  @Nested
  @DisplayName("영화 직접 넣기")
  class MovieLink {

    @Test
    @DisplayName(
        "A54 — 영화 첫 직접 넣기 M000369589(DUB, 6000초): TVING 작품 행 생성(외부 ID = 코드, MANUAL, DUB, 순서 1)·MANUAL"
            + " 링크, 이력 tving_attach·link_set 두 줄. 경로 PUT은 version 칸과 짧은 옛 코드 M38433을 받는다")
    void createsTitleRowOnFirstLink() {
      long movie = fixtures.createMovie(ponyoMovie(100));
      long audits = auditCount();

      CowatchTitleResult result = setMovieLink(movie, MOVIE, "DUB", 6000);

      List<Map<String, Object>> rows = ottRows(movie, "TVING");
      assertThat(rows).hasSize(1);
      Map<String, Object> row = rows.getFirst();
      assertThat(row.get("external_id")).isEqualTo(MOVIE);
      assertThat(row.get("found_by")).isEqualTo("MANUAL");
      assertThat(row.get("version")).isEqualTo("DUB");
      assertThat(row.get("attach_order")).isEqualTo(1);
      assertThat(row.get("bundle_code")).isNull();
      assertThat(row.get("start_cowatch_episode_id")).isNull();
      assertThat(row.get("title_mismatch")).isEqualTo(false);
      Map<String, Object> link = link(movie, 1);
      assertThat(link.get("video_id")).isEqualTo(MOVIE);
      assertThat(link.get("link_source")).isEqualTo("MANUAL");
      assertThat(link.get("ott_title_ref")).isEqualTo(row.get("id"));
      assertThat(link.get("runtime_sec")).isEqualTo(6000);
      assertThat(result.ottTitles())
          .filteredOn(title -> title.provider().equals("TVING"))
          .singleElement()
          .satisfies(
              title -> {
                assertThat(title.titleId()).isEqualTo(MOVIE);
                assertThat(title.foundBy()).isEqualTo("MANUAL");
                assertThat(title.version()).isEqualTo("DUB");
              });
      assertThat(auditCount()).isEqualTo(audits + 2);
      assertThat(auditDetails("cowatch_title.tving_attach").getLast())
          .contains("\"tvingTitleId\": \"" + MOVIE + "\"")
          .contains("\"version\": \"DUB\"")
          .contains("\"bundleCode\": null")
          .contains("\"collector\": \"EXTENSION\"");
      assertThat(auditDetails("cowatch_title.link_set").getLast())
          .contains("\"provider\": \"TVING\"")
          .contains("\"to\": {\"videoId\": \"" + MOVIE + "\", \"linkSource\": \"MANUAL\"}");

      long other = fixtures.createMovie(yourName());
      MvcTestResult put =
          mvc.put()
              .uri("/v1/cowatch-titles/" + other + "/episodes/" + ep(other, 1) + "/tving-link")
              .session(session())
              .contentType(MediaType.APPLICATION_JSON)
              .content(
                  ("{\"videoId\":\"%s\",\"ownerTvingTitleId\":\"%s\",\"runtimeSec\":6420,"
                          + "\"openingSec\":null,\"recapSec\":null,\"version\":\"SUB\","
                          + "\"extensionVersion\":\"%s\"}")
                      .formatted(SHORT_MOVIE, SHORT_MOVIE, EXT)
                      .getBytes(StandardCharsets.UTF_8))
              .exchange();
      assertThat(put).hasStatusOk();
      assertThat(ottRows(other, "TVING").getFirst().get("version")).isEqualTo("SUB");
      assertThat(link(other, 1).get("video_id")).isEqualTo(SHORT_MOVIE);
      assertThat(ottRows(other, "TVING").getFirst().get("external_id")).isEqualTo(SHORT_MOVIE);
    }

    @Test
    @DisplayName(
        "A55 — 영화에 E 코드·owner ≠ videoId·owner null·owner P·version 없음·version RAW는 400, 행·링크·이력 0")
    void rejectsMovieShape() {
      long movie = fixtures.createMovie(ponyoMovie(100));
      long audits = auditCount();

      assertFails(
          () -> setLinkRaw(movie, 1, "E004200018", "M000369589", "SUB", null),
          ErrorCode.INVALID_REQUEST);
      assertFails(
          () -> setLinkRaw(movie, 1, MOVIE, OTHER_MOVIE, "SUB", null), ErrorCode.INVALID_REQUEST);
      assertFails(() -> setLinkRaw(movie, 1, MOVIE, null, "SUB", null), ErrorCode.INVALID_REQUEST);
      assertFails(
          () -> setLinkRaw(movie, 1, MOVIE, "P000369589", "SUB", null), ErrorCode.INVALID_REQUEST);
      assertFails(() -> setLinkRaw(movie, 1, MOVIE, MOVIE, null, null), ErrorCode.INVALID_REQUEST);
      assertFails(() -> setLinkRaw(movie, 1, MOVIE, MOVIE, "RAW", null), ErrorCode.INVALID_REQUEST);

      assertThat(ottRows(movie, "TVING")).isEmpty();
      assertThat(link(movie, 1)).isNull();
      assertThat(auditCount()).isEqualTo(audits);
    }

    @Test
    @DisplayName(
        "A56 — TV 작품에 M 코드(owner 시부야)·owner M·E 코드에 version SUB는 400이고 링크는 그대로, version 키 없는 E 코드는 지금처럼 들어간다")
    void rejectsMovieFieldsOnTv() {
      long titleId = jujutsu();
      attach(titleId, title(collected(HOEOK, null, hoeok()), "SUB", ep(titleId, 25)));
      attach(titleId, title(collected(SHIBUYA, null, shibuya(17)), "SUB", null));

      assertFails(
          () -> setLinkRaw(titleId, 47, MOVIE, SHIBUYA, null, null), ErrorCode.INVALID_REQUEST);
      assertFails(
          () -> setLinkRaw(titleId, 47, "E004200018", MOVIE, null, null),
          ErrorCode.INVALID_REQUEST);
      assertFails(
          () -> setLinkRaw(titleId, 47, "E004200018", SHIBUYA, "SUB", null),
          ErrorCode.INVALID_REQUEST);
      assertThat(link(titleId, 47)).isNull();

      setLinkRaw(titleId, 47, "E004200018", SHIBUYA, null, 1440);
      assertThat(link(titleId, 47).get("video_id")).isEqualTo("E004200018");
    }

    @Test
    @DisplayName(
        "A57 — 같은 M 다시 넣기(DUB·7000초)는 200 무변경(판 SUB·길이 그대로, 이력 0), 다른 M은 422 OTHER_TITLE,"
            + " 다른 영화가 쓰는 M은 409이고 그 영화에 작품 행이 생기지 않는다")
    void reinsertsSameMovieCode() {
      long movie = fixtures.createMovie(ponyoMovie(100));
      setMovieLink(movie, MOVIE, "SUB", 6000);
      long audits = auditCount();

      CowatchTitleResult same = setMovieLink(movie, MOVIE, "DUB", 7000);

      assertThat(auditCount()).as("무변경은 이력 없음").isEqualTo(audits);
      assertThat(ottRows(movie, "TVING"))
          .singleElement()
          .satisfies(row -> assertThat(row.get("version")).isEqualTo("SUB"));
      assertThat(link(movie, 1).get("runtime_sec")).isEqualTo(6000);
      assertThat(same.episodes().getFirst().links())
          .filteredOn(link -> link.provider().equals("TVING"))
          .singleElement()
          .satisfies(link -> assertThat(link.linkSource()).isEqualTo("MANUAL"));

      assertRejected(() -> setMovieLink(movie, OTHER_MOVIE, "SUB", null), "OTHER_TITLE");
      assertThat(ottRows(movie, "TVING")).hasSize(1);
      assertThat(link(movie, 1).get("video_id")).isEqualTo(MOVIE);

      long other = fixtures.createMovie(yourName());
      long beforeOther = auditCount();
      assertFails(() -> setMovieLink(other, MOVIE, "SUB", null), ErrorCode.TVING_EPISODE_IN_USE);
      assertThat(ottRows(other, "TVING")).isEmpty();
      assertThat(auditCount()).isEqualTo(beforeOther);
    }

    @Test
    @DisplayName(
        "A58 — 영화 링크 지우기(T7)는 링크 행을 지우고 TVING 작품 행도 soft delete, 이력 link_clear·tving_detach."
            + " 그 뒤 다른 M을 넣으면 새 행(순서 2), 빈 칸 지우기는 200 무변경")
    void clearingMovieLinkDetachesTitle() {
      long movie = fixtures.createMovie(ponyoMovie(100));
      setMovieLink(movie, MOVIE, "SUB", 6000);
      long audits = auditCount();

      CowatchTitleResult cleared = clearTvingLink(movie, 1);

      assertThat(link(movie, 1)).isNull();
      assertThat(ottRows(movie, "TVING")).isEmpty();
      assertThat(
              count(
                  "SELECT count(*) FROM cowatch_ott_title WHERE cowatch_title_id = :id"
                      + " AND external_id = '"
                      + MOVIE
                      + "' AND deleted_at IS NOT NULL",
                  movie))
          .isEqualTo(1);
      assertThat(cleared.ottTitles()).noneMatch(title -> title.provider().equals("TVING"));
      assertThat(auditCount()).isEqualTo(audits + 2);
      assertThat(auditDetails("cowatch_title.link_clear").getLast())
          .contains("\"provider\": \"TVING\"")
          .contains("\"videoId\": \"" + MOVIE + "\"");
      assertThat(auditDetails("cowatch_title.tving_detach").getLast())
          .contains("\"tvingTitleId\": \"" + MOVIE + "\"");

      setMovieLink(movie, OTHER_MOVIE, "DUB", null);
      assertThat(ottRows(movie, "TVING"))
          .singleElement()
          .satisfies(
              row -> {
                assertThat(row.get("external_id")).isEqualTo(OTHER_MOVIE);
                assertThat(row.get("attach_order")).isEqualTo(2);
                assertThat(row.get("version")).isEqualTo("DUB");
              });

      clearTvingLink(movie, 1);
      long afterClear = auditCount();
      clearTvingLink(movie, 1);
      assertThat(auditCount()).isEqualTo(afterClear);
    }

    @Test
    @DisplayName("A59 — 영화 작품의 다시 수집(T4)·실패 보고(T5)는 직접 넣은 링크가 있어도 422 MOVIE, 링크·상태 행·이력 그대로")
    void rejectsMovieRefresh() {
      long movie = fixtures.createMovie(ponyoMovie(100));
      setMovieLink(movie, MOVIE, "SUB", 6000);
      long audits = auditCount();

      assertRejected(() -> refresh(movie, collected(S1, null, s1())), "MOVIE");
      assertRejected(() -> report(movie, "collect-timeout", null, null), "MOVIE");
      assertRejected(() -> report(movie, "tving-unavailable", null, S1), "MOVIE");

      assertThat(link(movie, 1).get("video_id")).isEqualTo(MOVIE);
      assertThat(
              count(
                  "SELECT count(*) FROM cowatch_title_ott_status WHERE cowatch_title_id = :id"
                      + " AND provider = 'TVING'",
                  movie))
          .isZero();
      assertThat(auditCount()).isEqualTo(audits);
    }

    @Test
    @DisplayName(
        "A60 — 영화 떼기(T8) 경로 M000369589는 링크·행을 지우고 이력 tving_detach manualCount 1, 안 붙은 M·짧은 M1은 404,"
            + " TV 작품에 M 경로·숫자 없는 M은 400")
    void detachesMovieByMoviePath() {
      long movie = fixtures.createMovie(ponyoMovie(100));
      setMovieLink(movie, MOVIE, "SUB", 6000);

      assertFails(() -> detach(movie, OTHER_MOVIE), ErrorCode.TVING_TITLE_NOT_ATTACHED);
      detach(movie, MOVIE);

      assertThat(link(movie, 1)).isNull();
      assertThat(ottRows(movie, "TVING")).isEmpty();
      assertThat(auditDetails("cowatch_title.tving_detach").getLast())
          .contains("\"tvingTitleId\": \"" + MOVIE + "\"")
          .contains("\"manualCount\": 1")
          .contains("\"autoCount\": 0")
          .contains("\"cleared\": [1]");

      long titleId = jujutsu();
      attach(titleId, title(collected(HOEOK, null, hoeok()), "SUB", ep(titleId, 25)));
      assertFails(() -> detach(titleId, MOVIE), ErrorCode.INVALID_REQUEST);
      assertFails(() -> detach(movie, "M"), ErrorCode.INVALID_REQUEST);
      assertFails(() -> detach(movie, "M1"), ErrorCode.TVING_TITLE_NOT_ATTACHED);
      assertThat(tvingCodes(titleId)).containsExactlyElementsOf(hoeok());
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
  @DisplayName("이력·제목")
  class Audit {

    @Test
    @DisplayName("A42 — 이력 조회 action=cowatch_title.tving_attach는 200, 줄이 있다")
    void filtersTvingActions() {
      long titleId = jujutsu();
      attachA4(titleId);

      var page =
          historyService.page(
              new CowatchHistoryQuery(
                  String.valueOf(titleId), "cowatch_title.tving_attach", null, null));

      assertThat(page.totalCount()).isEqualTo(2);
    }

    @Test
    @DisplayName(
        "A43 — 붙인 뒤 작품 조회·목록·이력에 「회옥」·「시부야」 0, OTT 행에 제목 칸 없음, tvingEpisodeTitles는 붙이기 응답에만")
    void neverStoresTvingTitles() throws Exception {
      long titleId = jujutsu();
      TvingCollectResult attached =
          attach(
              titleId,
              title(collected(HOEOK, "주술회전 2기 : 회옥 · 옥절", hoeok()), "SUB", ep(titleId, 25)),
              title(collected(SHIBUYA, "주술회전 2기 : 시부야 사변", shibuya(18)), "SUB", null));
      assertThat(attached.tvingEpisodeTitles()).hasSize(23);

      for (String uri :
          List.of(
              "/v1/cowatch-titles/" + titleId,
              "/v1/cowatch-titles",
              "/v1/cowatch-titles/history?titleId=" + titleId)) {
        String body =
            mvc.get().uri(uri).session(session()).exchange().getResponse().getContentAsString();
        assertThat(body).as(uri).doesNotContain("회옥").doesNotContain("시부야");
      }
      assertThat(
              count(
                  "SELECT count(*) FROM information_schema.columns WHERE table_name ="
                      + " 'cowatch_ott_title' AND column_name LIKE '%title' AND :id > 0",
                  titleId))
          .isZero();
    }
  }

  // ─────────────────────────── 장면 ───────────────────────────

  /** 주술회전 1기 24화(통산 1~24)·2기 23화(통산 25~47), 24분(저장 1,560초). 3기는 {@code season3}화. */
  private static Show jujutsuShow(int season3) {
    List<ShowEpisode> episodes = new ArrayList<>();
    for (int n = 1; n <= 24; n++) {
      episodes.add(CowatchFixtures.episode(1, n, LocalDate.of(2020, 10, 3).plusWeeks(n - 1), 24));
    }
    for (int n = 1; n <= 23; n++) {
      episodes.add(CowatchFixtures.episode(2, n, LocalDate.of(2023, 7, 6).plusWeeks(n - 1), 24));
    }
    for (int n = 1; n <= season3; n++) {
      episodes.add(CowatchFixtures.episode(3, n, LocalDate.of(2025, 1, 9).plusWeeks(n - 1), 24));
    }
    return new Show(JJK_TMDB, "주술회전", "Jujutsu Kaisen", "呪術廻戦", "ja", episodes, 0);
  }

  private long jujutsu() {
    return fixtures.createTitle(jujutsuShow(0));
  }

  /** 같은 모양의 다른 같이보기 작품 — TMDB 번호만 다르다. */
  private long jujutsu(long tmdbOffset) {
    Show base = jujutsuShow(0);
    return fixtures.createTitle(
        new Show(
            JJK_TMDB + tmdbOffset,
            base.nameKo(),
            base.nameEn(),
            base.originalName(),
            "ja",
            base.episodes(),
            0));
  }

  /** 넷플릭스 1기 24화만 붙은 주술회전. */
  private long jujutsuWithNetflix() {
    long titleId = jujutsu();
    fixtures.attach(titleId, netflixS1(), "WIKIDATA");
    return titleId;
  }

  private static ObjectNode netflixS1() {
    return netflix(JJK_NETFLIX, "주술회전", netflixVideos());
  }

  private static List<Long> netflixVideos() {
    return LongStream.rangeClosed(1, 24).map(n -> 81_234_566L + n).boxed().toList();
  }

  /** A4 — 회옥·옥절(start 2기 1화)·시부야(null)를 한 번에 붙인다. */
  private TvingCollectResult attachA4(long titleId) {
    return attach(
        titleId,
        title(collected(HOEOK, null, hoeok()), "SUB", ep(titleId, 25)),
        title(collected(SHIBUYA, null, shibuya(18)), "SUB", null));
  }

  /** TVING 47 — 1기(1~24)·회옥(25~29)·시부야(30~47). */
  private void attachAllTving(long titleId) {
    attach(
        titleId,
        title(collected(S1, null, s1()), "SUB", null),
        title(collected(HOEOK, null, hoeok()), "SUB", null),
        title(collected(SHIBUYA, null, shibuya(18)), "SUB", null));
  }

  private TvingCollectResult refreshAllTving(long titleId) {
    return refresh(
        titleId,
        collected(S1, null, s1()),
        collected(HOEOK, null, hoeok()),
        collected(SHIBUYA, null, shibuya(18)));
  }

  /** A26 장면 — 회옥(25~29)·시부야 17화(30~46)·47에 직접 링크 E004200018(출처 시부야, 1440초). */
  private long jujutsuA26() {
    long titleId = jujutsu();
    attach(titleId, title(collected(HOEOK, null, hoeok()), "SUB", ep(titleId, 25)));
    attach(titleId, title(collected(SHIBUYA, null, shibuya(17)), "SUB", null));
    setLink(titleId, 47, "E004200018", SHIBUYA, 1440, null);
    return titleId;
  }

  private static List<String> s1() {
    List<String> codes = new ArrayList<>(List.of("E003278306", "E003285159"));
    codes.addAll(codes("E0033000%02d", 3, 24));
    return codes;
  }

  private static List<String> hoeok() {
    return codes("E00410000%d", 1, 5);
  }

  private static List<String> shibuya(int count) {
    return codes("E0042000%02d", 1, count);
  }

  private static List<String> s3() {
    return codes("E0043000%02d", 1, 12);
  }

  private static List<String> codes(String format, int from, int to) {
    return IntStream.rangeClosed(from, to).mapToObj(format::formatted).toList();
  }

  // ─────────────────────────── 본문 ───────────────────────────

  /** 확장이 모은 작품 하나 — 1기 1화는 1446초·오프닝 [0,11]·요약 0~0, 회옥은 1436초, 나머지 1440초. */
  private static ObjectNode collected(String tvingTitleId, String title, List<String> codes) {
    ObjectNode collected = JSON.objectNode();
    collected.put("tvingTitleId", tvingTitleId);
    collected.put("bundleCode", "T100003269");
    collected.put("seasonNo", 1);
    if (title == null) {
      collected.putNull("title");
    } else {
      collected.put("title", title);
    }
    ArrayNode episodes = collected.putArray("episodes");
    for (int index = 0; index < codes.size(); index++) {
      String code = codes.get(index);
      ObjectNode episode = episodes.addObject();
      episode.put("videoId", code);
      episode.put("number", index + 1);
      episode.put("title", "%d화".formatted(index + 1));
      episode.put(
          "runtimeSec",
          code.equals("E003278306") ? 1446 : code.startsWith("E004100") ? 1436 : 1440);
      if (code.equals("E003278306")) {
        episode.set("openingSec", JSON.arrayNode().add(0).add(11));
        episode.set("recapSec", JSON.arrayNode().add(0).add(0));
      } else {
        episode.putNull("openingSec");
        episode.putNull("recapSec");
      }
    }
    return collected;
  }

  private static ObjectNode title(ObjectNode collected, String version, Long start) {
    ObjectNode title = JSON.objectNode();
    title.set("collected", collected);
    title.put("version", version);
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

  private com.yris.admin.cowatch.service.CowatchTvingService tvingService() {
    return fixtures.tvingService();
  }

  private TvingPreviewResult preview(long titleId, ObjectNode... titles) {
    return tvingService().preview(new TvingPreviewQuery(titleId, array(titles), EXT));
  }

  private TvingCollectResult attach(long titleId, ObjectNode... titles) {
    return tvingService().attach(new AttachTvingTitlesCommand(titleId, array(titles), EXT, ACTOR));
  }

  private TvingCollectResult refresh(long titleId, ObjectNode... collected) {
    return tvingService().refresh(new RefreshTvingCommand(titleId, array(collected), EXT, ACTOR));
  }

  private CowatchTitleResult report(long titleId, String code, String reason, String tvingTitleId) {
    return tvingService()
        .reportRefreshFailure(
            new ReportTvingRefreshFailureCommand(
                titleId,
                code,
                reason,
                tvingTitleId == null ? null : JSON.stringNode(tvingTitleId),
                EXT,
                ACTOR));
  }

  private CowatchTitleResult setLink(
      long titleId, int cumulative, String code, String owner, Integer runtimeSec, int[] opening) {
    return tvingService()
        .setLink(
            new SetTvingLinkCommand(
                titleId,
                ep(titleId, cumulative),
                JSON.stringNode(code),
                owner == null ? JSON.nullNode() : JSON.stringNode(owner),
                runtimeSec == null ? JSON.nullNode() : JSON.numberNode(runtimeSec),
                opening == null
                    ? JSON.nullNode()
                    : JSON.arrayNode().add(opening[0]).add(opening[1]),
                JSON.nullNode(),
                null,
                EXT,
                ACTOR));
  }

  /**
   * T6 본문을 칸 그대로 올린다 — 영화 직접 넣기·종류별 검사용.
   *
   * @param owner null이면 JSON null
   * @param version null이면 키 없음
   */
  private CowatchTitleResult setLinkRaw(
      long titleId, int cumulative, String code, String owner, String version, Integer runtimeSec) {
    return tvingService()
        .setLink(
            new SetTvingLinkCommand(
                titleId,
                ep(titleId, cumulative),
                JSON.stringNode(code),
                owner == null ? JSON.nullNode() : JSON.stringNode(owner),
                runtimeSec == null ? JSON.nullNode() : JSON.numberNode(runtimeSec),
                JSON.nullNode(),
                JSON.nullNode(),
                version == null ? null : JSON.stringNode(version),
                EXT,
                ACTOR));
  }

  /** 영화 직접 넣기 — owner = 영화 코드(SD-40). */
  private CowatchTitleResult setMovieLink(
      long titleId, String movieCode, String version, Integer runtimeSec) {
    return setLinkRaw(titleId, 1, movieCode, movieCode, version, runtimeSec);
  }

  private CowatchTitleResult clearTvingLink(long titleId, int cumulative) {
    return tvingService()
        .clearLink(new ClearTvingLinkCommand(titleId, ep(titleId, cumulative), ACTOR));
  }

  private CowatchTitleResult detach(long titleId, String tvingTitleId) {
    return tvingService().detach(new DetachTvingTitleCommand(titleId, tvingTitleId, ACTOR));
  }

  private long addAndDeleteEpisode(long titleId) {
    long added =
        titleService
            .addEpisode(
                new AddEpisodeCommand(
                    titleId,
                    JSON.numberNode(1),
                    JSON.numberNode(25),
                    JSON.numberNode(1440),
                    null,
                    null,
                    null,
                    ACTOR))
            .cowatchEpisodeId();
    titleService.deleteEpisode(new DeleteEpisodeCommand(titleId, added, ACTOR));
    return added;
  }

  /** 흐름이 작품 행을 잠그기 직전에 다른 요청 하나를 다른 스레드에서 끝까지 돌린다 — 「검사와 잠금 사이」. */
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

  // ─────────────────────────── 읽기 ───────────────────────────

  private long ep(long titleId, int cumulative) {
    return fixtures.episodeId(titleId, cumulative);
  }

  /** 미리보기 짝 — {@code 회차 ID:코드}, 통산 순. */
  private List<String> pairs(long titleId, TvingPreviewResult.Title title) {
    return title.pairs().stream()
        .map(pair -> pair.cowatchEpisodeId() + ":" + pair.videoId())
        .toList();
  }

  /** 통산 {@code from}부터 코드를 차례로 짝지은 기대값. */
  private List<String> expectedPairs(long titleId, int from, List<String> codes) {
    return IntStream.range(0, codes.size())
        .mapToObj(index -> ep(titleId, from + index) + ":" + codes.get(index))
        .toList();
  }

  /** 그 회차의 TVING 링크 행 — 없으면 null. */
  private Map<String, Object> link(long titleId, int cumulative) {
    return linkOf(titleId, cumulative, "TVING");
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

  private long tvingRows(long titleId) {
    return count(
        """
        SELECT count(*) FROM cowatch_episode_link l JOIN cowatch_episode e ON e.id = l.cowatch_episode_id
         WHERE e.cowatch_title_id = :id AND l.provider = 'TVING'
        """,
        titleId);
  }

  private List<String> tvingCodes(long titleId) {
    return codesOf(titleId, "TVING");
  }

  private List<String> netflixCodes(long titleId) {
    return codesOf(titleId, "NETFLIX");
  }

  private List<String> codesOf(long titleId, String provider) {
    return cowatchDb
        .sql(
            """
            SELECT l.video_id FROM cowatch_episode_link l JOIN cowatch_episode e
              ON e.id = l.cowatch_episode_id
             WHERE e.cowatch_title_id = :id AND e.deleted_at IS NULL AND l.provider = :provider
               AND l.video_id IS NOT NULL
             ORDER BY e.cumulative_number
            """)
        .param("id", titleId)
        .param("provider", provider)
        .query(String.class)
        .list();
  }

  /** 옛 넷플릭스 칸 — 통산 순 (코드, 출처, 종류, 사라진 코드). */
  private List<Object> legacyColumns(long titleId) {
    return new ArrayList<>(
        cowatchDb
            .sql(
                """
                SELECT concat_ws('/', netflix_video_id, netflix_title_ref, link_source, gone_video_id)
                  FROM cowatch_episode WHERE cowatch_title_id = :id AND deleted_at IS NULL
                 ORDER BY cumulative_number
                """)
            .param("id", titleId)
            .query(String.class)
            .list());
  }

  /** 새 표 넷플릭스 링크를 옛 칸 모양으로 — 통산 순. */
  private List<Object> newNetflixAsLegacy(long titleId) {
    return new ArrayList<>(
        cowatchDb
            .sql(
                """
                SELECT concat_ws('/', l.video_id, l.ott_title_ref, l.link_source, l.gone_video_id)
                  FROM cowatch_episode e
                  LEFT JOIN cowatch_episode_link l
                    ON l.cowatch_episode_id = e.id AND l.provider = 'NETFLIX'
                 WHERE e.cowatch_title_id = :id AND e.deleted_at IS NULL
                 ORDER BY e.cumulative_number
                """)
            .param("id", titleId)
            .query(String.class)
            .list());
  }

  private void assertLegacyMatches(long titleId) {
    assertThat(legacyColumns(titleId)).isEqualTo(newNetflixAsLegacy(titleId));
    assertThat(
            count(
                """
                SELECT count(*) FROM cowatch_ott_title o
                  FULL JOIN cowatch_netflix_title n ON n.id = o.id
                 WHERE coalesce(o.cowatch_title_id, n.cowatch_title_id) = :id
                   AND (o.provider = 'NETFLIX' OR o.id IS NULL)
                   AND (o.id IS NULL OR n.id IS NULL
                        OR o.external_id <> n.netflix_title_id::text
                        OR o.deleted_at IS DISTINCT FROM n.deleted_at
                        OR o.leftover_video_ids <> n.leftover_video_ids::text[])
                """,
                titleId))
        .as("옛 표 = 새 넷플릭스 행(ID·작품·남는 회차·지운 시각)")
        .isZero();
  }

  private List<Map<String, Object>> ottRows(long titleId, String provider) {
    return cowatchDb
        .sql(
            "SELECT * FROM cowatch_ott_title WHERE cowatch_title_id = :id AND provider = :provider"
                + " AND deleted_at IS NULL ORDER BY attach_order")
        .param("id", titleId)
        .param("provider", provider)
        .query()
        .listOfRows();
  }

  private long count(String sql, long titleId) {
    return cowatchDb.sql(sql).param("id", titleId).query(Long.class).single();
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
              assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.TVING_INPUT_REJECTED);
              assertThat(exception.getProperties()).containsEntry("reason", reason);
            });
  }
}
