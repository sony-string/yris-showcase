package com.yris.admin.cowatch;

import static com.yris.admin.cowatch.CowatchFixtures.EXTENSION_VERSION;
import static com.yris.admin.cowatch.CowatchFixtures.FRIEREN_NETFLIX;
import static com.yris.admin.cowatch.CowatchFixtures.PONYO_NETFLIX;
import static com.yris.admin.cowatch.CowatchFixtures.PONYO_TMDB;
import static com.yris.admin.cowatch.CowatchFixtures.collected;
import static com.yris.admin.cowatch.CowatchFixtures.episode;
import static com.yris.admin.cowatch.CowatchFixtures.frierenShow;
import static com.yris.admin.cowatch.CowatchFixtures.manualCheck;
import static com.yris.admin.cowatch.CowatchFixtures.manualChecks;
import static com.yris.admin.cowatch.CowatchFixtures.netflix;
import static com.yris.admin.cowatch.CowatchFixtures.netflixMovie;
import static com.yris.admin.cowatch.CowatchFixtures.ponyoMovie;
import static com.yris.admin.cowatch.CowatchFixtures.show;
import static com.yris.admin.cowatch.CowatchFixtures.video;
import static com.yris.admin.cowatch.CowatchFixtures.videos;
import static com.yris.admin.cowatch.CowatchTmdbCollectIT.assertFails;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.BDDMockito.willAnswer;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.never;

import com.yris.admin.common.exception.ErrorCode;
import com.yris.admin.cowatch.dto.interdomain.query.CowatchTitlePageQuery;
import com.yris.admin.cowatch.dto.interdomain.query.NetflixPreviewQuery;
import com.yris.admin.cowatch.dto.interdomain.result.CowatchTitleResult;
import com.yris.admin.cowatch.dto.interdomain.result.NetflixCollectResult;
import com.yris.admin.cowatch.dto.interdomain.result.NetflixPreviewResult;
import com.yris.admin.cowatch.service.TmdbTitleKey;
import com.yris.admin.cowatch.service.TmdbTvClient.ShowEpisode;
import com.yris.admin.cowatch.service.WikidataClient.NetflixPairs;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * 넷플릭스 쪽 흐름 — 확장이 모은 결과로 미리 모으기·끼우기·다시 수집·실패 보고와 §5.3 병합의 DB 위 동작(SPEC §4 케이스 44~78, 164, 영화
 * 175~178).
 *
 * <p>서버는 넷플릭스를 부르지 않는다 — 어드민 확장이 모은 결과는 {@link CowatchFixtures}가 올리기 본문으로 만든다. 페이지 해석·탐색은 확장
 * (SPEC-FDH-230-ext), 본문 형식은 {@code ExtensionUploadValidatorTest}, 병합 규칙의 모서리는 {@code
 * NetflixMergeTest}가 본다.
 */
class CowatchNetflixCollectIT extends CowatchIntegrationTest {

  private static final long TENSEI_TMDB = 237_150L;
  private static final long TENSEI_NETFLIX = 81_769_856L;
  private static final long KOTARO_NETFLIX = 81_275_353L;

  @Nested
  @DisplayName("미리 모으기")
  class Preview {

    @Test
    @DisplayName("케이스 44 — 올린 38화가 올린 순서로, 빈 회차 38, 남는 회차 0, 쓰기·이력 없음")
    void previewsWithoutWriting() {
      long titleId = fixtures.createTitle(frierenShow(38));
      List<Long> reversed = new ArrayList<>(videos(1, 38));
      Collections.reverse(reversed);

      NetflixPreviewResult preview =
          preview(titleId, netflix(FRIEREN_NETFLIX, "장송의 프리렌", reversed));

      assertThat(preview.episodes())
          .extracting(NetflixPreviewResult.Episode::netflixVideoId)
          .containsExactlyElementsOf(reversed);
      assertThat(preview.emptyEpisodeCount()).isEqualTo(38);
      assertThat(preview.leftoverCount()).isZero();
      assertThat(preview.inUseSkipped()).isZero();
      assertThat(preview.titleMismatch()).isFalse();
      assertThat(count("SELECT count(*) FROM cowatch_netflix_title")).isZero();
      assertThat(count("SELECT count(*) FROM cowatch_episode WHERE netflix_video_id IS NOT NULL"))
          .isZero();
      assertThat(auditCount()).as("작품 추가 한 줄뿐").isEqualTo(1);
    }

    @Test
    @DisplayName(
        "케이스 44b — 실제 서블릿 경로로 #9 Content-Length 2,097,152는 크기로 막지 않고, 2,097,153은 400 invalid-request·쓰기 없음")
    void limitsBodySize() throws Exception {
      long titleId = fixtures.createTitle(frierenShow(38));
      String collected = netflix(FRIEREN_NETFLIX, "장송의 프리렌", videos(1, 38)).toString();
      String previewBody =
          "{\"collected\": %s, \"extensionVersion\": \"0.1.0\"}".formatted(collected);
      String attachBody =
          "{\"collected\": %s, \"foundBy\": \"WIKIDATA\", \"extensionVersion\": \"0.1.0\"}"
              .formatted(collected);

      assertThat(upload(titleId, "netflix-previews", padded(previewBody, 2_097_152))).hasStatusOk();
      MvcTestResult rejected = upload(titleId, "netflix-previews", padded(previewBody, 2_097_153));
      assertThat(rejected)
          .hasStatus(HttpStatus.BAD_REQUEST)
          .bodyJson()
          .extractingPath("$.type")
          .isEqualTo("invalid-request");
      assertThat(rejected.getResponse().getContentAsString()).contains("at most 2097152 bytes");
      assertThat(upload(titleId, "netflix-titles", padded(attachBody, 2_097_153)))
          .hasStatus(HttpStatus.BAD_REQUEST);

      assertThat(count("SELECT count(*) FROM cowatch_netflix_title")).isZero();
      assertThat(auditCount()).as("작품 추가 한 줄뿐").isEqualTo(1);
    }

    @Test
    @DisplayName("케이스 55 — 이미 붙은 작품을 미리 모으면 409, 쓰기 없음")
    void rejectsAttachedTitle() {
      long titleId = fixtures.linkedFrieren();
      long before = auditCount();

      assertFails(
          () -> preview(titleId, netflix(FRIEREN_NETFLIX, "장송의 프리렌", videos(1, 38))),
          ErrorCode.NETFLIX_TITLE_ALREADY_ATTACHED);
      assertThat(count("SELECT count(*) FROM cowatch_netflix_title")).isEqualTo(1);
      assertThat(auditCount()).isEqualTo(before);
    }

    @Test
    @DisplayName("케이스 164 — 넷플릭스 작품명이 없으면 netflixTitle 「넷플릭스 81726714」, titleMismatch 거짓, 계산값은 그대로")
    void fillsMissingNetflixTitle() {
      long titleId = fixtures.createTitle(frierenShow(36));
      NetflixPreviewResult named =
          preview(titleId, netflix(FRIEREN_NETFLIX, "장송의 프리렌", videos(1, 38)));

      clearInvocations(titleRepository);
      NetflixPreviewResult unnamed =
          preview(titleId, netflix(FRIEREN_NETFLIX, null, videos(1, 38)));

      assertThat(unnamed.netflixTitle()).isEqualTo("넷플릭스 81726714");
      assertThat(unnamed.titleMismatch()).as("견줄 이름이 없다 — 채운 이름과 대조하지 않는다").isFalse();
      then(titleRepository).should(never()).sameNormalizedTitle(any(), any(), any());
      assertThat(unnamed.emptyEpisodeCount()).isEqualTo(36);
      assertThat(unnamed.leftoverCount()).isEqualTo(2);
      assertThat(unnamed)
          .as("작품명 말고는 이름이 있을 때와 같다")
          .usingRecursiveComparison()
          .ignoringFields("netflixTitle")
          .isEqualTo(named);
      assertThat(count("SELECT count(*) FROM cowatch_netflix_title")).isZero();
    }
  }

  @Nested
  @DisplayName("끼우기")
  class Attach {

    @Test
    @DisplayName(
        "케이스 56 — 처음 끼우기: 38/38 AUTO, attachOrder 1, linked 38, 목록 netflixFoundBy [WIKIDATA]")
    void attachesFirstTitle() {
      long titleId = fixtures.createTitle(frierenShow(38));

      NetflixCollectResult result =
          fixtures.attach(titleId, netflix(FRIEREN_NETFLIX, "장송의 프리렌", videos(1, 38)), "WIKIDATA");

      assertThat(result.summary().linked()).isEqualTo(38);
      assertThat(result.summary().gone()).isEmpty();
      assertThat(result.summary().returned()).isEmpty();
      assertThat(result.result().episodes())
          .allSatisfy(e -> assertThat(e.linkSource()).isEqualTo("AUTO"));
      assertThat(result.result().episodes().get(24).netflixVideoId()).isEqualTo(video(25));
      assertThat(result.result().netflixTitles())
          .singleElement()
          .satisfies(n -> assertThat(n.foundBy()).isEqualTo("WIKIDATA"));
      assertThat(result.netflixEpisodeTitles()).hasSize(38);
      assertThat(
              cowatchDb
                  .sql("SELECT attach_order FROM cowatch_netflix_title")
                  .query(Integer.class)
                  .single())
          .isEqualTo(1);
      assertThat(
              titleService
                  .list(new CowatchTitlePageQuery(null, null, null, null, null))
                  .items()
                  .getFirst()
                  .netflixFoundBy())
          .containsExactly("WIKIDATA");
      assertThat(result.result().lastCollectedAt()).as("끼우기는 last_*를 건드리지 않는다").isEqualTo(NOW);
    }

    @Test
    @DisplayName("케이스 57 — 주소로 직접 찾은 전생 귀족 24화를 올리면 24/24, foundBy MANUAL")
    void attachesManuallyFoundTitle() {
      long titleId = fixtures.createTitle(show(TENSEI_TMDB, "전생 귀족, 감정 스킬로 성공하다", episodes(24)));

      NetflixCollectResult result =
          fixtures.attach(
              titleId, netflix(TENSEI_NETFLIX, "전생 귀족, 감정 스킬로 성공하다", tenseiVideos(24)), "MANUAL");

      assertThat(result.summary().linked()).isEqualTo(24);
      assertThat(result.result().netflixTitles().getFirst().foundBy()).isEqualTo("MANUAL");
      assertThat(result.result().status()).isEqualTo("OK");
    }

    @Test
    @DisplayName("케이스 49 — 제목이 정규화 뒤에도 다르면 titleMismatch 참이고 끼우기는 된다")
    void warnsOnTitleMismatch() {
      long titleId = fixtures.createTitle(show(TENSEI_TMDB, "전생 귀족, 감정 스킬로 성공하다", episodes(10)));

      NetflixCollectResult result =
          fixtures.attach(
              titleId, netflix(KOTARO_NETFLIX, "코타로는 1인 가구", tenseiVideos(10)), "MANUAL");

      assertThat(result.result().netflixTitles().getFirst().titleMismatch()).isTrue();
      assertThat(result.summary().linked()).isEqualTo(10);
      assertThat(
              cowatchDb
                  .sql("SELECT title_mismatch FROM cowatch_netflix_title")
                  .query(Boolean.class)
                  .single())
          .isTrue();
    }

    @Test
    @DisplayName("케이스 49 — 표기만 다른 제목(「장송의 프리렌!」)은 정규화 뒤 같아 경고가 없다")
    void acceptsSpellingDifference() {
      long titleId = fixtures.createTitle(frierenShow(3));

      NetflixCollectResult result =
          fixtures.attach(titleId, netflix(FRIEREN_NETFLIX, "장송의  프리렌!", videos(1, 3)), "WIKIDATA");

      assertThat(result.result().netflixTitles().getFirst().titleMismatch()).isFalse();
    }

    @Test
    @DisplayName("케이스 62 — 38화로 미리 모은 뒤 끼우기에 37화를 올리면 끼우기 본문의 37화만 끼워진다")
    void attachesWhatIsUploaded() {
      long titleId = fixtures.createTitle(frierenShow(38));
      preview(titleId, netflix(FRIEREN_NETFLIX, "장송의 프리렌", videos(1, 38)));

      NetflixCollectResult result =
          fixtures.attach(titleId, netflix(FRIEREN_NETFLIX, "장송의 프리렌", videos(1, 37)), "WIKIDATA");

      assertThat(result.summary().linked()).isEqualTo(37);
      assertThat(fixtures.linkOf(titleId, 37)).isEqualTo(video(37));
      assertThat(fixtures.linkOf(titleId, 38)).isNull();
    }

    @Test
    @DisplayName("케이스 63 — 이미 붙은 작품은 잠그기 전에 409")
    void rejectsReattachBeforeLock() {
      long titleId = fixtures.linkedFrieren();
      clearInvocations(titleRepository);

      assertFails(
          () ->
              fixtures.attach(
                  titleId, netflix(FRIEREN_NETFLIX, "장송의 프리렌", videos(1, 38)), "WIKIDATA"),
          ErrorCode.NETFLIX_TITLE_ALREADY_ATTACHED);
      then(titleRepository).should(never()).findByIdForUpdate(anyLong());
    }

    @Test
    @DisplayName("케이스 63 — 검사와 잠금 사이에 다른 요청이 먼저 붙이면 잠근 뒤 인덱스 이름으로 409")
    void convertsUniqueIndexAfterLock() {
      long titleId = fixtures.createTitle(frierenShow(3));
      AtomicBoolean armed = new AtomicBoolean(true);
      willAnswer(
              invocation -> {
                if (armed.compareAndSet(true, false)) {
                  // 다른 요청의 붙이기 — 두 곳 쓰기(LD-2)처럼 새 표에 넣고 옛 표에 같은 ID로 넣는다.
                  long ottId =
                      cowatchDb
                          .sql(
                              """
                              INSERT INTO cowatch_ott_title (cowatch_title_id, provider, external_id,
                                                             found_by, attach_order)
                              VALUES (:titleId, 'NETFLIX', :netflixId, 'MANUAL', 1) RETURNING id
                              """)
                          .param("titleId", titleId)
                          .param("netflixId", Long.toString(FRIEREN_NETFLIX))
                          .query(Long.class)
                          .single();
                  cowatchDb
                      .sql(
                          """
                          INSERT INTO cowatch_netflix_title
                                 (id, cowatch_title_id, netflix_title_id, found_by, attach_order)
                          VALUES (:id, :titleId, :netflixId, 'MANUAL', 1)
                          """)
                      .param("id", ottId)
                      .param("titleId", titleId)
                      .param("netflixId", FRIEREN_NETFLIX)
                      .update();
                }
                return realAnswer(titleRepository).answer(invocation);
              })
          .given(titleRepository)
          .findByIdForUpdate(anyLong());

      assertFails(
          () ->
              fixtures.attach(
                  titleId, netflix(FRIEREN_NETFLIX, "장송의 프리렌", videos(1, 3)), "WIKIDATA"),
          ErrorCode.NETFLIX_TITLE_ALREADY_ATTACHED);
    }

    @Test
    @DisplayName("케이스 64 — 다른 작품이 쓰는 28개를 건너뛰고 다음 ID로 채움, 남는 회차에 안 넣음")
    void skipsIdsUsedByOtherTitle() {
      long titleA = fixtures.createTitle(show(1L, "A", episodes(28)));
      fixtures.attach(titleA, netflix(FRIEREN_NETFLIX, "A", videos(1, 38)), "WIKIDATA");
      long titleB = fixtures.createTitle(show(2L, "B", episodes(10)));

      NetflixCollectResult result =
          fixtures.attach(titleB, netflix(FRIEREN_NETFLIX, "B", videos(1, 38)), "WIKIDATA");

      assertThat(result.summary().inUseSkipped()).isEqualTo(28);
      assertThat(result.summary().linked()).isEqualTo(10);
      assertThat(result.summary().leftover()).isZero();
      assertThat(result.result().episodes().getFirst().netflixVideoId()).isEqualTo(video(29));
      assertThat(result.result().netflixTitles().getFirst().leftoverVideoIds()).isEmpty();
    }

    @Test
    @DisplayName("케이스 66 — 400·409로 거부된 끼우기는 last_* 그대로, 이력 0줄")
    void skipsAuditOnRejectedAttach() {
      long titleId = fixtures.linkedFrieren();
      long before = auditCount();

      assertFails(
          () ->
              fixtures.attach(
                  titleId, netflix(FRIEREN_NETFLIX, "장송의 프리렌", List.of(0L)), "WIKIDATA"),
          ErrorCode.INVALID_REQUEST);
      assertFails(
          () ->
              fixtures.attach(
                  titleId, netflix(FRIEREN_NETFLIX, "장송의 프리렌", videos(1, 38)), "WIKIDATA"),
          ErrorCode.NETFLIX_TITLE_ALREADY_ATTACHED);

      CowatchTitleResult result = titleService.detail(titleId);
      assertThat(result.lastError()).isNull();
      assertThat(result.lastCollectedAt()).isEqualTo(NOW);
      assertThat(auditCount()).isEqualTo(before);
    }
  }

  @Nested
  @DisplayName("다시 수집")
  class Refresh {

    @Test
    @DisplayName("케이스 69 — 자동 링크만 다시 끼우고 직접 링크는 그대로")
    void refillsOnlyAutoLinks() {
      long titleId = fixtures.linkedFrieren();
      fixtures.execute(
          "UPDATE cowatch_episode SET link_source = 'MANUAL' WHERE cowatch_title_id = :id AND cumulative_number = 10",
          Map.of("id", titleId));
      fixtures.execute(
          """
          UPDATE cowatch_episode SET netflix_video_id = NULL, netflix_title_ref = NULL, link_source = NULL
           WHERE cowatch_title_id = :id AND cumulative_number IN (5, 6)
          """,
          Map.of("id", titleId));

      NetflixCollectResult result = refreshFrieren(titleId, videos(1, 38));

      assertThat(result.summary().linked()).isEqualTo(2);
      assertThat(fixtures.linkOf(titleId, 5)).isEqualTo(video(5));
      assertThat(fixtures.episodeRow(titleId, 10).get("link_source")).isEqualTo("MANUAL");
      assertThat(fixtures.linkOf(titleId, 10)).isEqualTo(video(10));
    }

    @Test
    @DisplayName(
        "케이스 75 — 프리렌 collected 1개 + manualChecks: result·summary·netflixEpisodeTitles(올린 회차 중 제목이 있는 것)")
    void returnsResultSummaryAndUploadedTitles() {
      long titleId = fixtures.linkedFrieren();
      fixtures.execute(
          """
          UPDATE cowatch_episode SET netflix_video_id = 81799999, link_source = 'MANUAL'
           WHERE cowatch_title_id = :id AND cumulative_number = 38
          """,
          Map.of("id", titleId));
      JsonNode frieren = netflix(FRIEREN_NETFLIX, "장송의 프리렌", videos(1, 37));
      ((ObjectNode) frieren.get("episodes").get(36)).putNull("title");

      NetflixCollectResult result =
          fixtures.refresh(
              titleId,
              collected(frieren),
              manualChecks(manualCheck(81_799_999L, FRIEREN_NETFLIX, "Episode")));

      assertThat(result.result().episodes()).hasSize(38);
      assertThat(result.summary().gone()).isEmpty();
      assertThat(result.netflixEpisodeTitles())
          .extracting(NetflixCollectResult.EpisodeTitle::netflixVideoId)
          .as("제목이 없는 37화는 빠진다")
          .containsExactlyElementsOf(videos(1, 36));
      assertThat(fixtures.linkOf(titleId, 38)).isEqualTo(81_799_999L);
      assertThat(result.result().lastCollectedAt()).isEqualTo(NOW);
    }

    @Test
    @DisplayName(
        "케이스 71·71b — 실제 서블릿 경로로 #11 manualChecks 답이 병합에 닿는다: 답 없음은 그대로, parentShowId null이면 사라짐, T면 돌아옴, 다른 작품이면 사라짐")
    void appliesManualChecksThroughHttp() throws Exception {
      long titleId = fixtures.linkedFrieren();
      fixtures.execute(
          """
          UPDATE cowatch_episode SET netflix_video_id = 81799999, link_source = 'MANUAL'
           WHERE cowatch_title_id = :id AND cumulative_number = 38
          """,
          Map.of("id", titleId));
      JsonNode frieren = netflix(FRIEREN_NETFLIX, "장송의 프리렌", videos(1, 37));

      MvcTestResult unanswered = refreshOverHttp(titleId, frieren, manualChecks());
      assertThat(unanswered).hasStatusOk();
      assertThat(unanswered).bodyJson().extractingPath("$.summary.gone").asArray().isEmpty();
      assertThat(fixtures.linkOf(titleId, 38)).as("답이 없는 직접 링크는 그대로").isEqualTo(81_799_999L);

      MvcTestResult dead =
          refreshOverHttp(titleId, frieren, manualChecks(manualCheck(81_799_999L, null, null)));
      assertThat(dead).bodyJson().extractingPath("$.summary.gone").asArray().containsExactly(38);
      assertThat(fixtures.linkOf(titleId, 38)).isNull();
      assertThat(fixtures.episodeRow(titleId, 38).get("gone_video_id")).isEqualTo(81_799_999L);

      MvcTestResult back =
          refreshOverHttp(
              titleId, frieren, manualChecks(manualCheck(81_799_999L, FRIEREN_NETFLIX, "Episode")));
      assertThat(back)
          .bodyJson()
          .extractingPath("$.summary.returned")
          .asArray()
          .containsExactly(38);
      assertThat(fixtures.linkOf(titleId, 38)).isEqualTo(81_799_999L);
      assertThat(fixtures.episodeRow(titleId, 38).get("link_source")).isEqualTo("MANUAL");

      MvcTestResult moved =
          refreshOverHttp(
              titleId, frieren, manualChecks(manualCheck(81_799_999L, 81_000_000L, "Episode")));
      assertThat(moved).bodyJson().extractingPath("$.summary.gone").asArray().containsExactly(38);
      assertThat(fixtures.episodeRow(titleId, 38).get("gone_video_id")).isEqualTo(81_799_999L);
    }

    @Test
    @DisplayName("케이스 75b — 붙은 작품 둘 중 하나만 collected에 있으면 400, 링크·last*·이력 그대로")
    void rejectsMissingAttachedTitle() {
      long titleId = fixtures.createTitle(frierenShow(38));
      fixtures.attach(titleId, netflix(FRIEREN_NETFLIX, "1기", videos(1, 28)), "WIKIDATA");
      fixtures.attach(titleId, netflix(81_726_715L, "2기", videos(29, 38)), "MANUAL");
      fixtures.execute(
          "UPDATE cowatch_episode SET netflix_video_id = NULL, netflix_title_ref = NULL, link_source = NULL"
              + " WHERE cumulative_number = 1",
          Map.of());
      long before = auditCount();

      assertFails(
          () ->
              fixtures.refresh(
                  titleId,
                  collected(netflix(FRIEREN_NETFLIX, "1기", videos(1, 28))),
                  manualChecks()),
          ErrorCode.INVALID_REQUEST);

      assertThat(fixtures.linkOf(titleId, 1)).isNull();
      CowatchTitleResult result = titleService.detail(titleId);
      assertThat(result.lastError()).isNull();
      assertThat(result.lastCollectedAt()).isEqualTo(NOW);
      assertThat(auditCount()).isEqualTo(before);
    }

    @Test
    @DisplayName("케이스 75c — collected의 붙지 않은 81999999는 무시하고 붙은 작품만 합친다, 붙은 행이 생기지 않는다")
    void ignoresUnattachedTitles() {
      long titleId = fixtures.createTitle(frierenShow(40));
      fixtures.attach(titleId, netflix(FRIEREN_NETFLIX, "장송의 프리렌", videos(1, 38)), "WIKIDATA");

      NetflixCollectResult result =
          fixtures.refresh(
              titleId,
              collected(
                  netflix(FRIEREN_NETFLIX, "장송의 프리렌", videos(1, 38)),
                  netflix(81_999_999L, "다른 작품", List.of(81_999_001L, 81_999_002L))),
              manualChecks());

      assertThat(result.summary().linked()).isZero();
      assertThat(fixtures.linkOf(titleId, 39)).isNull();
      assertThat(
              count("SELECT count(*) FROM cowatch_netflix_title WHERE netflix_title_id = 81999999"))
          .isZero();
      assertThat(
              count(
                  "SELECT count(*) FROM cowatch_episode WHERE netflix_video_id IN (81999001, 81999002)"))
          .isZero();
    }

    @Test
    @DisplayName(
        "케이스 75f — 서블릿 경로로 #11 collected·manualChecks 키 없음·배열 아님은 400, 둘 다 []는 통과, #9·#10 collected 없음·객체 아님도 400")
    void requiresUploadFieldsOverHttp() {
      long titleId = fixtures.linkedFrieren();
      long bare = fixtures.createTitle(show(1L, "붙은 작품 없음", episodes(2)));
      String frieren = netflix(FRIEREN_NETFLIX, "장송의 프리렌", videos(1, 38)).toString();
      String list = collected(netflix(FRIEREN_NETFLIX, "장송의 프리렌", videos(1, 38))).toString();
      String version = "\"extensionVersion\": \"%s\"".formatted(EXTENSION_VERSION);
      long before = auditCount();

      assertInvalidRequest(
          upload(titleId, "netflix-refresh", json("{\"manualChecks\": [], %s}", version)),
          "collected must be an array");
      assertInvalidRequest(
          upload(
              titleId,
              "netflix-refresh",
              json("{\"collected\": %s, \"manualChecks\": [], %s}", frieren, version)),
          "collected must be an array");
      assertInvalidRequest(
          upload(titleId, "netflix-refresh", json("{\"collected\": %s, %s}", list, version)),
          "manualChecks must be an array");
      assertInvalidRequest(
          upload(
              titleId,
              "netflix-refresh",
              json("{\"collected\": %s, \"manualChecks\": {}, %s}", list, version)),
          "manualChecks must be an array");
      assertThat(
              upload(
                  bare,
                  "netflix-refresh",
                  json("{\"collected\": [], \"manualChecks\": [], %s}", version)))
          .as("둘 다 []는 필수 칸 검사를 지난다")
          .hasStatusOk();

      for (String path : List.of("netflix-previews", "netflix-titles")) {
        String foundBy = path.equals("netflix-titles") ? "\"foundBy\": \"WIKIDATA\", " : "";
        assertInvalidRequest(
            upload(bare, path, json("{%s%s}", foundBy, version)), "collected must be an object");
        assertInvalidRequest(
            upload(bare, path, json("{\"collected\": %s, %s%s}", list, foundBy, version)),
            "collected must be an object");
      }

      assertThat(count("SELECT count(*) FROM cowatch_netflix_title")).as("프리렌 하나뿐").isEqualTo(1);
      assertThat(fixtures.linkOf(titleId, 1)).isEqualTo(video(1));
      assertThat(auditCount()).isEqualTo(before);
      for (long id : List.of(titleId, bare)) {
        assertThat(titleService.detail(id).lastCollectedAt()).isEqualTo(NOW);
      }
    }

    @Test
    @DisplayName("케이스 76 — 붙은 작품이 없으면 collected []에 200 빈 summary, 쓰기·이력 없음")
    void skipsWithoutAttachedTitles() {
      long titleId = fixtures.createTitle(frierenShow(3));

      NetflixCollectResult result = fixtures.refresh(titleId, collected(), manualChecks());

      assertThat(result.summary()).isEqualTo(NetflixCollectResult.Summary.empty());
      assertThat(result.netflixEpisodeTitles()).isEmpty();
      assertThat(auditCount()).isEqualTo(1);
      assertThat(titleService.detail(titleId).lastCollectedAt()).isEqualTo(NOW);
    }

    @Test
    @DisplayName(
        "케이스 77(SPEC-FDH-409-admin §5.4로 바뀜) — TMDB 실패 상태에서 넷플릭스 다시 수집이 성공해도 작품 칸 TMDB 실패는 그대로, 넷플릭스 상태 행만 성공")
    void keepsTmdbFailureOnOttSuccess() {
      long titleId = fixtures.linkedFrieren();
      fixtures.execute(
          """
          UPDATE cowatch_title SET last_error_stage = 'TMDB', last_error_code = 'tmdb-unavailable',
                 last_error_message = 'down' WHERE id = :id
          """,
          Map.of("id", titleId));

      CowatchTitleResult result = refreshFrieren(titleId, videos(1, 38)).result();

      assertThat(result.lastError().stage()).isEqualTo("TMDB");
      assertThat(result.status()).isEqualTo("FAILED");
      assertThat(result.ottStatus().getFirst().lastError()).isNull();
      assertThat(result.ottStatus().getFirst().lastCollectedAt()).isEqualTo(NOW);
      assertThat(result.lastCollectedAt()).isEqualTo(NOW);
    }

    @Test
    @DisplayName("케이스 78 — 한 번의 다시 수집에서 A가 비운 ID를 B가 들여와도 위반 없이 커밋")
    void movesIdBetweenAttachedTitles() {
      long titleId = fixtures.createTitle(frierenShow(20));
      fixtures.attach(titleId, netflix(FRIEREN_NETFLIX, "1기", videos(1, 10)), "WIKIDATA");
      fixtures.attach(titleId, netflix(81_726_715L, "2기", videos(11, 19)), "MANUAL");

      NetflixCollectResult result =
          fixtures.refresh(
              titleId,
              collected(
                  netflix(FRIEREN_NETFLIX, "1기", videos(1, 9)),
                  netflix(81_726_715L, "2기", videos(10, 19))),
              manualChecks());

      assertThat(result.summary().gone()).containsExactly(10);
      assertThat(fixtures.linkOf(titleId, 20)).isEqualTo(video(10));
    }
  }

  @Nested
  @DisplayName("다시 수집 실패 보고")
  class FailureReport {

    @Test
    @DisplayName(
        "케이스 73 — 붙은 작품 둘, #23 {netflix-unavailable, 둘째}: 200, FAILED, lastCollected* 갱신, 링크 그대로, 실패 줄")
    void recordsReportedFailure() {
      long titleId = fixtures.createTitle(frierenShow(38));
      fixtures.attach(titleId, netflix(FRIEREN_NETFLIX, "1기", videos(1, 28)), "WIKIDATA");
      fixtures.attach(titleId, netflix(81_726_715L, "2기", videos(29, 38)), "MANUAL");
      testClock().advance(Duration.ofMinutes(5));
      Instant reportedAt = testClock().instant();
      long before = auditCount();

      CowatchTitleResult result =
          fixtures.reportFailure(titleId, "netflix-unavailable", null, 81_726_715L);

      assertThat(result.status()).isEqualTo("FAILED");
      assertThat(result.ottStatus().getFirst().lastError().stage()).isEqualTo("NETFLIX");
      assertThat(result.ottStatus().getFirst().lastError().code()).isEqualTo("netflix-unavailable");
      assertThat(result.ottStatus().getFirst().lastError().message())
          .isEqualTo("reported by admin extension: netflix-unavailable");
      assertThat(result.lastCollectedAt()).isEqualTo(reportedAt);
      assertThat(result.lastCollectedBy()).isEqualTo(ACTOR);
      assertThat(fixtures.linkOf(titleId, 1)).isEqualTo(video(1));
      assertThat(fixtures.linkOf(titleId, 38)).isEqualTo(video(38));
      assertThat(auditCount()).isEqualTo(before + 1);
      assertThat(lastAuditAction()).isEqualTo("cowatch_title.netflix_refresh");
      assertThat(lastAuditDetail())
          .contains(
              "\"outcome\": \"FAILED\"",
              "\"stage\": \"NETFLIX\"",
              "\"code\": \"netflix-unavailable\"",
              "\"netflixTitleId\": 81726715");
    }

    @Test
    @DisplayName(
        "케이스 74 — #23 {netflix-input-rejected, NOT_AVAILABLE, 81726714}: message에 사유, 실패 줄 netflixTitleId·reason")
    void recordsReportedRejection() {
      long titleId = fixtures.linkedFrieren();

      CowatchTitleResult result =
          fixtures.reportFailure(
              titleId, "netflix-input-rejected", "NOT_AVAILABLE", FRIEREN_NETFLIX);

      assertThat(result.ottStatus().getFirst().lastError().stage()).isEqualTo("NETFLIX");
      assertThat(result.ottStatus().getFirst().lastError().code())
          .isEqualTo("netflix-input-rejected");
      assertThat(result.ottStatus().getFirst().lastError().message())
          .isEqualTo("reported by admin extension: netflix-input-rejected NOT_AVAILABLE");
      assertThat(lastAuditDetail())
          .contains(
              "\"code\": \"netflix-input-rejected\"",
              "\"netflixTitleId\": 81726714",
              "\"reason\": \"NOT_AVAILABLE\"");
    }

    @Test
    @DisplayName("케이스 74c — 붙은 작품이 없거나 netflixTitleId 81999999가 붙어 있지 않으면 400, last*·이력 그대로")
    void rejectsReportForUnattachedTitle() {
      long bare = fixtures.createTitle(show(1L, "붙은 작품 없음", episodes(2)));
      long titleId = fixtures.linkedFrieren();
      long before = auditCount();

      assertFails(
          () -> fixtures.reportFailure(bare, "netflix-unavailable", null, FRIEREN_NETFLIX),
          ErrorCode.INVALID_REQUEST);
      assertFails(
          () -> fixtures.reportFailure(titleId, "netflix-unavailable", null, 81_999_999L),
          ErrorCode.INVALID_REQUEST);

      for (long id : List.of(bare, titleId)) {
        CowatchTitleResult result = titleService.detail(id);
        assertThat(result.lastError()).isNull();
        assertThat(result.lastCollectedAt()).isEqualTo(NOW);
      }
      assertThat(auditCount()).isEqualTo(before);
    }

    @Test
    @DisplayName(
        "케이스 74d — #23 {collect-timeout, netflixTitleId null}: 200, lastError collect-timeout, 실패 줄에 netflixTitleId 없음")
    void recordsReportedTimeout() {
      long titleId = fixtures.linkedFrieren();

      CowatchTitleResult result = fixtures.reportFailure(titleId, "collect-timeout", null, null);

      assertThat(result.ottStatus().getFirst().lastError().stage()).isEqualTo("NETFLIX");
      assertThat(result.ottStatus().getFirst().lastError().code()).isEqualTo("collect-timeout");
      assertThat(lastAuditDetail())
          .contains("\"code\": \"collect-timeout\"")
          .doesNotContain("netflixTitleId")
          .doesNotContain("reason");
    }
  }

  @Nested
  @DisplayName("영화(SD-32·ARCH LD-14)")
  class Movie {

    @Test
    @DisplayName("케이스 175 — 영화 작품의 짝 조회는 (MOVIE, 12429)로 묻고 [70106454]를 준다")
    void pairsMovieByKind() {
      long titleId = fixtures.createMovie(ponyoMovie(100));
      given(wikidataClient.netflixIdsByTmdb(eq(List.of(TmdbTitleKey.movie(PONYO_TMDB))), any()))
          .willReturn(
              new NetflixPairs(
                  Map.of(TmdbTitleKey.movie(PONYO_TMDB), List.of(PONYO_NETFLIX)), NetflixPairs.OK));

      assertThat(collectService.netflixCandidates(titleId).netflixTitleIds())
          .containsExactly(PONYO_NETFLIX);
    }

    @Test
    @DisplayName(
        "케이스 176 — 영화 끼우기: 회차 하나(videoId = 작품 ID, seasonName null) 미리 모으기 emptyEpisodeCount 1"
            + " → 끼우기 AUTO 70106454·linked 1")
    void attachesMovie() {
      long titleId = fixtures.createMovie(ponyoMovie(100));
      ObjectNode ponyo = netflixMovie(PONYO_NETFLIX, "벼랑 위의 포뇨");

      NetflixPreviewResult preview = preview(titleId, ponyo);
      NetflixCollectResult attached = fixtures.attach(titleId, ponyo, "WIKIDATA");

      assertThat(preview.emptyEpisodeCount()).isEqualTo(1);
      assertThat(preview.leftoverCount()).isZero();
      assertThat(preview.titleMismatch()).isFalse();
      assertThat(attached.summary().linked()).isEqualTo(1);
      assertThat(attached.result().episodes())
          .singleElement()
          .satisfies(
              row -> {
                assertThat(row.netflixVideoId()).isEqualTo(PONYO_NETFLIX);
                assertThat(row.netflixTitleId()).isEqualTo(PONYO_NETFLIX);
                assertThat(row.linkSource()).isEqualTo("AUTO");
              });
      assertThat(attached.result().status()).isEqualTo("OK");
    }

    @Test
    @DisplayName(
        "케이스 177 — 영화 작품에 회차 2개 / videoId ≠ netflixTitleId / episodes [] / #11 원소 하나 위반은 400, 쓰기·이력 없음")
    void rejectsWrongMovieShape() {
      long titleId = fixtures.linkedPonyo();
      long before = auditCount();
      ObjectNode twoEpisodes = netflixMovie(PONYO_NETFLIX + 1, "포뇨 2");
      ((ArrayNode) twoEpisodes.get("episodes"))
          .addObject()
          .put("videoId", PONYO_NETFLIX + 2)
          .put("number", 2);

      for (ObjectNode wrong :
          List.of(
              twoEpisodes,
              netflix(PONYO_NETFLIX + 1, "포뇨 다른 회차", List.of(PONYO_NETFLIX + 5)),
              netflix(PONYO_NETFLIX + 1, "포뇨 빈 회차", List.of()))) {
        assertFails(() -> preview(titleId, wrong), ErrorCode.INVALID_REQUEST);
        assertFails(() -> fixtures.attach(titleId, wrong, "MANUAL"), ErrorCode.INVALID_REQUEST);
      }
      assertFails(
          () ->
              fixtures.refresh(
                  titleId,
                  collected(
                      netflixMovie(PONYO_NETFLIX, "벼랑 위의 포뇨"),
                      netflix(PONYO_NETFLIX + 1, "포뇨 다른 회차", List.of(PONYO_NETFLIX + 5))),
                  manualChecks()),
          ErrorCode.INVALID_REQUEST);
      assertInvalidRequest(
          refreshOverHttp(
              titleId,
              netflix(PONYO_NETFLIX, "벼랑 위의 포뇨", List.of(PONYO_NETFLIX + 5)),
              manualChecks()),
          "for a movie title");

      assertThat(count("SELECT count(*) FROM cowatch_netflix_title")).isEqualTo(1);
      assertThat(fixtures.linkOf(titleId, 1)).isEqualTo(PONYO_NETFLIX);
      assertThat(auditCount()).isEqualTo(before);
    }

    @Test
    @DisplayName("케이스 44e·177 — TV 작품에 영화 모양(videoId = netflixTitleId)을 올리면 400, 쓰기·이력 없음")
    void rejectsMovieShapeOnTvTitle() {
      long titleId = fixtures.createTitle(frierenShow(3));
      long before = auditCount();
      ObjectNode movieShape = netflixMovie(FRIEREN_NETFLIX, "장송의 프리렌");

      assertFails(() -> preview(titleId, movieShape), ErrorCode.INVALID_REQUEST);
      assertFails(
          () -> fixtures.attach(titleId, movieShape, "WIKIDATA"), ErrorCode.INVALID_REQUEST);

      assertThat(count("SELECT count(*) FROM cowatch_netflix_title")).isZero();
      assertThat(auditCount()).isEqualTo(before);
    }

    @Test
    @DisplayName(
        "케이스 178 — 영화 다시 수집: 같은 모양을 #11로 올리면 링크 그대로·linked 0"
            + " / #23 NOT_AVAILABLE이면 lastError {NETFLIX, netflix-input-rejected}")
    void refreshesMovie() {
      long titleId = fixtures.linkedPonyo();

      NetflixCollectResult refreshed =
          fixtures.refresh(
              titleId, collected(netflixMovie(PONYO_NETFLIX, "벼랑 위의 포뇨")), manualChecks());

      assertThat(refreshed.summary().linked()).isZero();
      assertThat(refreshed.summary().gone()).isEmpty();
      assertThat(fixtures.linkOf(titleId, 1)).isEqualTo(PONYO_NETFLIX);

      CowatchTitleResult failed =
          fixtures.reportFailure(titleId, "netflix-input-rejected", "NOT_AVAILABLE", PONYO_NETFLIX);

      assertThat(failed.ottStatus().getFirst().lastError().stage()).isEqualTo("NETFLIX");
      assertThat(failed.ottStatus().getFirst().lastError().code())
          .isEqualTo("netflix-input-rejected");
      assertThat(fixtures.linkOf(titleId, 1)).isEqualTo(PONYO_NETFLIX);
    }
  }

  private MvcTestResult upload(long titleId, String path, byte[] body) {
    return mvc.post()
        .uri("/v1/cowatch-titles/" + titleId + "/" + path)
        .session(session())
        .contentType(MediaType.APPLICATION_JSON)
        .content(body)
        .exchange();
  }

  private static byte[] json(String template, Object... args) {
    return template.formatted(args).getBytes(StandardCharsets.UTF_8);
  }

  private static void assertInvalidRequest(MvcTestResult result, String detail) {
    assertThat(result)
        .hasStatus(HttpStatus.BAD_REQUEST)
        .bodyJson()
        .extractingPath("$.type")
        .isEqualTo("invalid-request");
    assertThat(result).bodyJson().extractingPath("$.detail").asString().contains(detail);
  }

  /** JSON 뒤를 공백으로 채워 정확히 {@code length}바이트로 만든다 — 공백은 JSON 해석에 영향이 없다. */
  private static byte[] padded(String json, int length) {
    byte[] content = json.getBytes(StandardCharsets.UTF_8);
    byte[] padded = new byte[length];
    Arrays.fill(padded, (byte) ' ');
    System.arraycopy(content, 0, padded, 0, content.length);
    return padded;
  }

  private NetflixPreviewResult preview(long titleId, JsonNode collected) {
    return collectService.netflixPreview(
        new NetflixPreviewQuery(titleId, collected, EXTENSION_VERSION));
  }

  private NetflixCollectResult refreshFrieren(long titleId, List<Long> videoIds) {
    return fixtures.refresh(
        titleId, collected(netflix(FRIEREN_NETFLIX, "장송의 프리렌", videoIds)), manualChecks());
  }

  /** #11을 실제 서블릿 경로로 — 본문 JSON 해석부터 병합까지 지난다. */
  private MvcTestResult refreshOverHttp(long titleId, JsonNode title, JsonNode manualChecks) {
    String body =
        "{\"collected\": %s, \"manualChecks\": %s, \"extensionVersion\": \"%s\"}"
            .formatted(collected(title), manualChecks, EXTENSION_VERSION);
    return upload(titleId, "netflix-refresh", body.getBytes(StandardCharsets.UTF_8));
  }

  private static List<ShowEpisode> episodes(int count) {
    List<ShowEpisode> episodes = new ArrayList<>();
    for (int n = 1; n <= count; n++) {
      episodes.add(episode(1, n, LocalDate.of(2024, 1, 1).plusWeeks(n - 1), 24));
    }
    return episodes;
  }

  private static List<Long> tenseiVideos(int count) {
    List<Long> ids = new ArrayList<>();
    for (int n = 1; n <= count; n++) {
      ids.add(81_770_000L + n);
    }
    return ids;
  }

  private long count(String sql) {
    return cowatchDb.sql(sql).query(Long.class).single();
  }

  private String lastAuditDetail() {
    return adminDb
        .sql("SELECT detail::text FROM admin_audit_log ORDER BY id DESC LIMIT 1")
        .query(String.class)
        .single();
  }

  private String lastAuditAction() {
    return adminDb
        .sql("SELECT action FROM admin_audit_log ORDER BY id DESC LIMIT 1")
        .query(String.class)
        .single();
  }
}
