package com.yris.admin.song.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;

import com.yris.admin.common.exception.ErrorCode;
import com.yris.admin.crossdb.guidegen.entity.SongLinkView;
import com.yris.admin.crossdb.guidegen.entity.SongReviewQueueView;
import com.yris.admin.song.dto.interdomain.command.ApproveSongLinkCommand;
import com.yris.admin.song.dto.interdomain.command.CancelSlotJudgmentsCommand;
import com.yris.admin.song.dto.interdomain.command.RecordSongLinkVerificationCommand;
import com.yris.admin.song.dto.interdomain.command.RegisterManualSongLinkCommand;
import com.yris.admin.song.dto.interdomain.command.RegisterSongCommand;
import com.yris.admin.song.dto.interdomain.result.SongListResult;
import com.yris.admin.song.exception.SongException;
import com.yris.admin.song.service.SongContractGateway.PendingJudgment;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/**
 * 계약 <strong>앞</strong>의 선판정 — 사전 검증 3종·URL 화이트리스트·부재·자리당 1건 방어.
 *
 * <p>게이트웨이를 목으로 세운다. 여기서 보는 것은 «계약을 부르기 전에 제 사유로 거절하는가»와 «무엇을 계약에 넘기는가»이고, 계약 자체의 거부는 통합 테스트가 실제 함수
 * 위에서 본다.
 */
class SongServiceTest {

  private static final long ANIME_ID = 21L;

  private static final String SONG_KEY = "21:music-releases:memories";

  private static final String ACTOR = "김민우";

  private SongContractGateway contractGateway;

  private SongService songService;

  @BeforeEach
  void setUp() {
    contractGateway = mock(SongContractGateway.class);
    songService = new SongService(contractGateway);
  }

  @Nested
  @DisplayName("곡 저장의 사전 검증 3종")
  class SongValidation {

    /** 저장은 계약 어휘 셋만 받는다 — 목록 응답이 미지 종류값을 통과시키는 것과는 별개 축이다(케이스 12). */
    @Test
    @DisplayName("종류 어휘 밖은 invalid-request로 거절하고 계약을 부르지 않는다")
    void rejectsKindOutsideVocabulary() {
      assertInvalid(
          () ->
              songService.registerSong(
                  new RegisterSongCommand(
                      ANIME_ID, "Memories", "", "OP (TV size)", "1-47", ACTOR)));
      then(contractGateway)
          .should(never())
          .registerSong(anyLong(), any(), any(), any(), any(), any());
    }

    @Test
    @DisplayName("곡명이 공백뿐이면 invalid-request로 거절한다")
    void rejectsBlankTitle() {
      assertInvalid(
          () ->
              songService.registerSong(
                  new RegisterSongCommand(ANIME_ID, "   ", "", "OP", "1-47", ACTOR)));
    }

    @Test
    @DisplayName("회차 범위가 비면 invalid-request로 거절한다")
    void rejectsBlankEpisodeRange() {
      assertInvalid(
          () ->
              songService.registerSong(
                  new RegisterSongCommand(ANIME_ID, "Memories", "", "OP", " ", ACTOR)));
    }

    /** 형태의 최종 검증은 계약 SQL이다 — 서버가 형태를 미리 가르면 규칙 사본이 두 벌이 된다(ARCH §6 LD-4). */
    @Test
    @DisplayName("회차 범위의 형태는 검증하지 않고 그대로 계약에 넘긴다")
    void passesEpisodeRangeShapeThrough() {
      songService.registerSong(
          new RegisterSongCommand(ANIME_ID, "Memories", null, "ED", "第1話～第47話", ACTOR));

      then(contractGateway)
          .should()
          .registerSong(ANIME_ID, "Memories", "", "ED", "第1話～第47話", ACTOR);
    }
  }

  @Nested
  @DisplayName("수기 URL 화이트리스트")
  class ManualUrlValidation {

    /** 계약은 url 존재만 검사한다 — 신뢰 경계 검증이 이 거절이다(케이스 19). */
    @Test
    @DisplayName("허용 밖 호스트는 invalid-request로 거절하고 계약을 부르지 않는다")
    void rejectsUnknownHost() {
      assertInvalid(() -> registerManual("youtube", "https://example.com/watch?v=abc"));
      then(contractGateway)
          .should(never())
          .enqueueManualLink(anyLong(), any(), any(), any(), any());
    }

    @Test
    @DisplayName("youtube 자리에 Spotify 주소는 invalid-request로 거절한다")
    void rejectsPlatformMismatch() {
      assertInvalid(
          () -> registerManual("youtube", "https://open.spotify.com/track/12MSmLSGPWulxOPvYBy5Ss"));
    }

    @Test
    @DisplayName("호스트를 해석할 수 없는 문자열도 invalid-request다")
    void rejectsUnparsableUrl() {
      assertInvalid(() -> registerManual("youtube", "죽은 링크"));
    }

    @Test
    @DisplayName("플랫폼 어휘 밖 경로 값은 invalid-request다")
    void rejectsUnknownPlatform() {
      assertInvalid(() -> registerManual("melon", "https://youtu.be/abc"));
    }

    @Test
    @DisplayName("허용 호스트와 www. 변형은 통과해 그대로 적재된다")
    void acceptsAllowedHosts() {
      SongReviewQueueView song = queueRow(SONG_KEY);
      given(contractGateway.findQueueRows(ANIME_ID)).willReturn(List.of(song));
      given(contractGateway.findOpenJudgments(ANIME_ID)).willReturn(List.of());

      registerManual("youtube", "https://youtu.be/4Vk0LItAhwI");
      registerManual("youtube", "https://www.youtube.com/watch?v=4Vk0LItAhwI");
      registerManual("spotify", "https://open.spotify.com/track/12MSmLSGPWulxOPvYBy5Ss");

      then(contractGateway)
          .should()
          .enqueueManualLink(ANIME_ID, SONG_KEY, "youtube", "https://youtu.be/4Vk0LItAhwI", ACTOR);
      then(contractGateway)
          .should()
          .enqueueManualLink(
              ANIME_ID, SONG_KEY, "youtube", "https://www.youtube.com/watch?v=4Vk0LItAhwI", ACTOR);
      then(contractGateway)
          .should()
          .enqueueManualLink(
              ANIME_ID,
              SONG_KEY,
              "spotify",
              "https://open.spotify.com/track/12MSmLSGPWulxOPvYBy5Ss",
              ACTOR);
    }

    private void registerManual(String platform, String url) {
      songService.registerManualLink(
          new RegisterManualSongLinkCommand(ANIME_ID, SONG_KEY, platform, url, ACTOR));
    }
  }

  @Nested
  @DisplayName("링크 부재와 작품 어긋남")
  class LinkAbsence {

    @Test
    @DisplayName("없는 링크의 승인은 not-found로 거절하고 계약을 부르지 않는다")
    void rejectsApproveOnMissingLink() {
      UUID linkId = UUID.randomUUID();
      given(contractGateway.findLink(linkId)).willReturn(Optional.empty());

      assertThatThrownBy(
              () -> songService.approve(new ApproveSongLinkCommand(ANIME_ID, linkId, ACTOR)))
          .isInstanceOf(SongException.class)
          .extracting(exception -> ((SongException) exception).getErrorCode())
          .isEqualTo(ErrorCode.NOT_FOUND);
      then(contractGateway).should(never()).enqueueApprove(any(), anyString());
    }

    /** 남의 작품 링크가 실존 신호를 나르지 않게 — 경로의 작품과 어긋나면 같은 부재다. */
    @Test
    @DisplayName("다른 작품의 링크도 부재로 판정한다")
    void treatsForeignAnimeLinkAsMissing() {
      UUID linkId = UUID.randomUUID();
      SongLinkView foreign = link(99L);
      given(contractGateway.findLink(linkId)).willReturn(Optional.of(foreign));

      assertThatThrownBy(
              () -> songService.approve(new ApproveSongLinkCommand(ANIME_ID, linkId, ACTOR)))
          .isInstanceOf(SongException.class)
          .extracting(exception -> ((SongException) exception).getErrorCode())
          .isEqualTo(ErrorCode.NOT_FOUND);
    }
  }

  @Nested
  @DisplayName("자리당 미소화 판정 1건")
  class SlotGuard {

    /** 겹쳐 쌓이면 소화 순서에 따라 결과가 갈린다(케이스 17 — ARCH §6 LD-3). */
    @Test
    @DisplayName("미소화 판정이 걸린 자리의 재적재는 judgment-pending으로 거절한다")
    void rejectsSecondJudgmentOnSlot() {
      UUID linkId = UUID.randomUUID();
      SongLinkView owned = link(ANIME_ID);
      given(contractGateway.findLink(linkId)).willReturn(Optional.of(owned));
      given(contractGateway.findOpenJudgments(ANIME_ID))
          .willReturn(List.of(pending("song_link_confirm")));

      assertThatThrownBy(
              () -> songService.approve(new ApproveSongLinkCommand(ANIME_ID, linkId, ACTOR)))
          .isInstanceOf(SongException.class)
          .extracting(exception -> ((SongException) exception).getErrorCode())
          .isEqualTo(ErrorCode.JUDGMENT_PENDING);
      then(contractGateway).should(never()).enqueueApprove(any(), anyString());
    }

    /** 수기 등록도 같은 방어다 — 자리 지목 방식만 다르다. */
    @Test
    @DisplayName("수기 등록도 그 자리의 미소화 판정에 걸린다")
    void manualRegistrationHitsSameGuard() {
      SongReviewQueueView song = queueRow(SONG_KEY);
      given(contractGateway.findQueueRows(ANIME_ID)).willReturn(List.of(song));
      given(contractGateway.findOpenJudgments(ANIME_ID))
          .willReturn(List.of(pending("song_link_reject")));

      assertThatThrownBy(
              () ->
                  songService.registerManualLink(
                      new RegisterManualSongLinkCommand(
                          ANIME_ID, SONG_KEY, "youtube", "https://youtu.be/abc", ACTOR)))
          .isInstanceOf(SongException.class)
          .extracting(exception -> ((SongException) exception).getErrorCode())
          .isEqualTo(ErrorCode.JUDGMENT_PENDING);
    }
  }

  @Nested
  @DisplayName("자리 전량 회수")
  class SlotCancellation {

    /** 하나만 취소하면 나머지가 남아 소화 대기가 풀리지 않는다(케이스 21의 단위판). */
    @Test
    @DisplayName("그 자리의 미소화 명령 전량을 취소한다")
    void cancelsEveryJudgmentOnSlot() {
      PendingJudgment first = pending("song_link_confirm");
      PendingJudgment second = pending("song_link_reject");
      given(contractGateway.findOpenJudgments(ANIME_ID)).willReturn(List.of(first, second));

      songService.cancelSlotJudgments(
          new CancelSlotJudgmentsCommand(ANIME_ID, SONG_KEY, "youtube", ACTOR));

      then(contractGateway).should().cancelJudgment(first.commandId(), ACTOR);
      then(contractGateway).should().cancelJudgment(second.commandId(), ACTOR);
    }

    @Test
    @DisplayName("미소화 명령이 없으면 command-consumed로 거절한다")
    void rejectsCancelWithoutOpenJudgment() {
      given(contractGateway.findOpenJudgments(ANIME_ID)).willReturn(List.of());

      assertThatThrownBy(
              () ->
                  songService.cancelSlotJudgments(
                      new CancelSlotJudgmentsCommand(ANIME_ID, SONG_KEY, "youtube", ACTOR)))
          .isInstanceOf(SongException.class)
          .extracting(exception -> ((SongException) exception).getErrorCode())
          .isEqualTo(ErrorCode.COMMAND_CONSUMED);
    }

    /** 다른 자리의 명령은 이 자리의 회수 대상이 아니다 — 자리 격리(케이스 7의 명령 축). */
    @Test
    @DisplayName("다른 자리의 미소화 명령은 건드리지 않는다")
    void ignoresJudgmentsOnOtherSlots() {
      PendingJudgment other =
          new PendingJudgment(
              UUID.randomUUID(), "song_link_confirm", SONG_KEY, "spotify", null, Instant.now());
      given(contractGateway.findOpenJudgments(ANIME_ID)).willReturn(List.of(other));

      assertThatThrownBy(
              () ->
                  songService.cancelSlotJudgments(
                      new CancelSlotJudgmentsCommand(ANIME_ID, SONG_KEY, "youtube", ACTOR)))
          .isInstanceOf(SongException.class)
          .extracting(exception -> ((SongException) exception).getErrorCode())
          .isEqualTo(ErrorCode.COMMAND_CONSUMED);
      then(contractGateway).should(never()).cancelJudgment(any(), anyString());
    }
  }

  private static PendingJudgment pending(String commandType) {
    return new PendingJudgment(
        UUID.randomUUID(), commandType, SONG_KEY, "youtube", null, Instant.now());
  }

  @Nested
  @DisplayName("곡 목록 조립")
  class SongListAssembly {

    /** 행마다 조회하면 전량 응답의 전제가 깨진다(케이스 8 — ARCH §3). */
    @Test
    @DisplayName("곡·링크·명령 세 표면을 각각 한 번씩만 읽는다")
    void readsEachSurfaceOnce() {
      songService.listSongs(ANIME_ID);

      then(contractGateway).should(times(1)).findQueueRows(ANIME_ID);
      then(contractGateway).should(times(1)).findLinks(ANIME_ID);
      then(contractGateway).should(times(1)).findOpenJudgments(ANIME_ID);
    }

    /** 곡명 교정 직후 옛 키로 남은 링크 행이 여기 해당한다(케이스 29 — ARCH §7이 수용한 창). */
    @Test
    @DisplayName("곡 행에 붙지 못한 링크는 응답에서 떨어진다")
    void dropsOrphanLinks() {
      SongReviewQueueView song = queueRow(SONG_KEY);
      SongLinkView orphan = linkAt("21:music-releases:old-title", "youtube", "5.0");
      given(contractGateway.findQueueRows(ANIME_ID)).willReturn(List.of(song));
      given(contractGateway.findLinks(ANIME_ID)).willReturn(List.of(orphan));

      SongListResult result = songService.listSongs(ANIME_ID);

      assertThat(result.items()).hasSize(1);
      assertThat(result.items().get(0).slots().youtube().links()).isEmpty();
      assertThat(result.items().get(0).slots().spotify().links()).isEmpty();
    }

    /** 물질화 전 곡(수기 등재 직후)은 결합 키가 없다 — 목록에서 사라지면 안 되고 빈 자리로 선다(SPEC §3). */
    @Test
    @DisplayName("songKey 없는 곡도 빈 자리 2개로 선다")
    void standsSlotsForUnmaterializedSong() {
      SongReviewQueueView song = queueRow(null);
      given(contractGateway.findQueueRows(ANIME_ID)).willReturn(List.of(song));

      SongListResult result = songService.listSongs(ANIME_ID);

      assertThat(result.items()).hasSize(1);
      assertThat(result.items().get(0).songKey()).isNull();
      assertThat(result.items().get(0).slots().youtube().links()).isEmpty();
      assertThat(result.items().get(0).slots().youtube().pending()).isNull();
    }

    /** 같은 자리에 둘 이상이면(경합 창의 잔재) 최신 1건이다(SPEC §3 명령 축). */
    @Test
    @DisplayName("같은 자리의 미소화 명령이 여럿이면 최신 1건을 싣는다")
    void keepsLatestPendingPerSlot() {
      SongReviewQueueView song = queueRow(SONG_KEY);
      given(contractGateway.findQueueRows(ANIME_ID)).willReturn(List.of(song));
      Instant older = Instant.parse("2026-08-01T00:00:00Z");
      given(contractGateway.findOpenJudgments(ANIME_ID))
          .willReturn(
              List.of(
                  new PendingJudgment(
                      UUID.randomUUID(), "song_link_reject", SONG_KEY, "youtube", null, older),
                  new PendingJudgment(
                      UUID.randomUUID(),
                      "song_link_confirm",
                      SONG_KEY,
                      "youtube",
                      "https://youtu.be/abc",
                      older.plusSeconds(60))));

      SongListResult result = songService.listSongs(ANIME_ID);

      SongListResult.Pending pending = result.items().get(0).slots().youtube().pending();
      assertThat(pending.commandType()).isEqualTo("song_link_confirm");
      assertThat(pending.url()).isEqualTo("https://youtu.be/abc");
    }

    /** 두 뷰 모두 ORDER BY가 없어 순서는 서버가 확정한다(케이스 3·5 — ARCH §5). */
    @Test
    @DisplayName("실패 항목 머리(곡명순) → 곡 통산 오름차순, 자리 안은 점수 내림차순")
    void ordersRowsAndLinks() {
      SongReviewQueueView issueLate = issueRow("Utae!");
      SongReviewQueueView issueEarly = issueRow("Sailing Day");
      SongReviewQueueView songLate = songRow("We Are!", SONG_KEY, 48);
      SongReviewQueueView songEarly = songRow("Memories", "21:music-releases:m2", 1);
      SongLinkView low = linkAt(SONG_KEY, "youtube", "4.0");
      SongLinkView high = linkAt(SONG_KEY, "youtube", "7.5");
      given(contractGateway.findQueueRows(ANIME_ID))
          .willReturn(List.of(songLate, issueLate, songEarly, issueEarly));
      given(contractGateway.findLinks(ANIME_ID)).willReturn(List.of(low, high));

      SongListResult result = songService.listSongs(ANIME_ID);

      assertThat(result.items())
          .extracting(SongListResult.SongRow::title)
          .containsExactly("Sailing Day", "Utae!", "Memories", "We Are!");
      assertThat(result.items().get(3).slots().youtube().links())
          .extracting(SongListResult.Link::matchScore)
          .containsExactly(new java.math.BigDecimal("7.5"), new java.math.BigDecimal("4.0"));
    }
  }

  @Nested
  @DisplayName("수동 재확인 기록")
  class Verification {

    /** 재설정 일수는 링크의 플랫폼으로 서버가 정한다(SPEC §2) — 화면이 보낼 필드가 없는 이유다. */
    @Test
    @DisplayName("youtube 링크는 21일, spotify 링크는 30일로 재설정을 넘긴다")
    void picksDaysByPlatform() {
      UUID youtubeLink = UUID.randomUUID();
      UUID spotifyLink = UUID.randomUUID();
      SongLinkView youtube = link(ANIME_ID);
      SongLinkView spotify = mock(SongLinkView.class);
      given(spotify.getAnimeId()).willReturn(ANIME_ID);
      given(spotify.getPlatform()).willReturn("spotify");
      given(contractGateway.findLink(youtubeLink)).willReturn(Optional.of(youtube));
      given(contractGateway.findLink(spotifyLink)).willReturn(Optional.of(spotify));

      songService.recordVerification(
          new RecordSongLinkVerificationCommand(ANIME_ID, youtubeLink, ACTOR));
      songService.recordVerification(
          new RecordSongLinkVerificationCommand(ANIME_ID, spotifyLink, ACTOR));

      then(contractGateway).should().recordVerification(youtubeLink, 21, ACTOR);
      then(contractGateway).should().recordVerification(spotifyLink, 30, ACTOR);
    }

    @Test
    @DisplayName("없는 링크의 재확인은 not-found로 거절하고 계약을 부르지 않는다")
    void rejectsVerificationOnMissingLink() {
      UUID linkId = UUID.randomUUID();
      given(contractGateway.findLink(linkId)).willReturn(Optional.empty());

      assertThatThrownBy(
              () ->
                  songService.recordVerification(
                      new RecordSongLinkVerificationCommand(ANIME_ID, linkId, ACTOR)))
          .isInstanceOf(SongException.class)
          .extracting(exception -> ((SongException) exception).getErrorCode())
          .isEqualTo(ErrorCode.NOT_FOUND);
      then(contractGateway).should(never()).recordVerification(any(), anyInt(), anyString());
    }
  }

  @Nested
  @DisplayName("수기 등록의 곡 실존 선판정")
  class ManualSongExistence {

    /** 경로의 곡 키가 그 작품의 곡 행과 일치해야 한다(SPEC §3) — 물질화 전 곡도 부재다. */
    @Test
    @DisplayName("그 작품에 없는 곡 키의 수기 등록은 not-found로 거절한다")
    void rejectsManualLinkForUnknownSong() {
      given(contractGateway.findQueueRows(ANIME_ID)).willReturn(List.of());

      assertThatThrownBy(
              () ->
                  songService.registerManualLink(
                      new RegisterManualSongLinkCommand(
                          ANIME_ID, SONG_KEY, "youtube", "https://youtu.be/abc", ACTOR)))
          .isInstanceOf(SongException.class)
          .extracting(exception -> ((SongException) exception).getErrorCode())
          .isEqualTo(ErrorCode.NOT_FOUND);
      then(contractGateway)
          .should(never())
          .enqueueManualLink(anyLong(), any(), any(), any(), any());
    }
  }

  /** 곡 검수 행 목 — 수기 등록의 곡 실존 선판정과 목록 조립이 쓰는 결합 키만 세운다. */
  private static SongReviewQueueView queueRow(String songKey) {
    SongReviewQueueView row = mock(SongReviewQueueView.class);
    given(row.getSongKey()).willReturn(songKey);
    return row;
  }

  /** 읽기 전용 엔티티는 생성자가 닫혀 있어 목으로 세운다 — 이 테스트가 쓰는 것은 자리 좌표 세 값뿐이다. */
  private static SongLinkView link(long animeId) {
    SongLinkView link = mock(SongLinkView.class);
    given(link.getAnimeId()).willReturn(animeId);
    given(link.getSongKey()).willReturn(SONG_KEY);
    given(link.getPlatform()).willReturn("youtube");
    return link;
  }

  /** 조립 검증용 링크 목 — 자리 좌표와 정렬 축(점수·식별자)까지 세운다. */
  private static SongLinkView linkAt(String songKey, String platform, String matchScore) {
    SongLinkView link = mock(SongLinkView.class);
    given(link.getLinkId()).willReturn(UUID.randomUUID());
    given(link.getSongKey()).willReturn(songKey);
    given(link.getPlatform()).willReturn(platform);
    given(link.getMatchScore()).willReturn(new java.math.BigDecimal(matchScore));
    return link;
  }

  /** 등록 실패 항목 목 — 정렬 검증이 쓰는 축(사유·곡명)만 세운다. */
  private static SongReviewQueueView issueRow(String title) {
    SongReviewQueueView row = mock(SongReviewQueueView.class);
    given(row.getIssue()).willReturn("music_range_unparsed");
    given(row.getTitle()).willReturn(title);
    return row;
  }

  /** 곡 자산 행 목 — 정렬 검증이 쓰는 축(통산·곡명·결합 키)만 세운다. */
  private static SongReviewQueueView songRow(String title, String songKey, int startOrdinal) {
    SongReviewQueueView row = mock(SongReviewQueueView.class);
    given(row.getTitle()).willReturn(title);
    given(row.getSongKey()).willReturn(songKey);
    given(row.getStartOrdinal()).willReturn(startOrdinal);
    return row;
  }

  private static void assertInvalid(org.assertj.core.api.ThrowableAssert.ThrowingCallable call) {
    assertThatThrownBy(call)
        .isInstanceOf(SongException.class)
        .extracting(exception -> ((SongException) exception).getErrorCode())
        .isEqualTo(ErrorCode.INVALID_REQUEST);
  }
}
