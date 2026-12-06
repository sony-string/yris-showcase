package com.yris.admin.song.controller.external;

import static com.yris.admin.testsupport.AdminSessionTestSupport.ACCOUNT_ID;
import static com.yris.admin.testsupport.AdminSessionTestSupport.authenticatedSession;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.Mockito.never;

import com.yris.admin.song.dto.interdomain.command.ApproveSongLinkCommand;
import com.yris.admin.song.dto.interdomain.command.CancelSlotJudgmentsCommand;
import com.yris.admin.song.dto.interdomain.command.RecordSongLinkVerificationCommand;
import com.yris.admin.song.dto.interdomain.command.RegisterManualSongLinkCommand;
import com.yris.admin.song.dto.interdomain.command.RegisterSongCommand;
import com.yris.admin.song.dto.interdomain.command.RejectSongLinkCommand;
import com.yris.admin.song.dto.interdomain.result.SongListResult;
import com.yris.admin.song.service.SongService;
import com.yris.admin.testsupport.AdminSessionTestSupport;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;

/**
 * 삽입곡 링크 탭의 HTTP 경계 — <strong>경로가 값을 온전히 나르는가</strong>와 <strong>수행자가 어디서 오는가</strong>.
 *
 * <p>service를 목으로 세운다. 여기서 보는 것은 판정이 아니라 경로 세그먼트(콜론을 품는 곡 키·UUID 링크 식별자)와 본문이 명령으로 옮겨지는 배선이고, 판정
 * 자체는 통합 테스트가 실제 계약 위에서 본다.
 */
@WebMvcTest(SongController.class)
@Import(AdminSessionTestSupport.class)
class SongControllerTest {

  private static final String SONG_KEY = "21:music-releases:memories";

  private static final UUID LINK_ID = UUID.fromString("1a4aeace-ada6-5f50-bd18-86724e24a0d2");

  @Autowired private MockMvcTester mvc;

  @MockitoBean private SongService songService;

  @Nested
  @DisplayName("곡 저장")
  class SaveSong {

    /** 본문에 행위자를 실어도 계약에 가는 것은 세션 이름이어야 한다 — 아니면 누구든 남의 이름으로 감사 열을 채운다(케이스 25). */
    @Test
    @DisplayName("본문 4칸을 나르고 수행자는 세션에서 온다")
    void carriesBodyAndSessionActor() {
      assertThat(
              mvc.put()
                  .uri("/v1/anime/21/songs")
                  .session(authenticatedSession())
                  .contentType(MediaType.APPLICATION_JSON)
                  .content(
                      """
                      {"title": "Memories", "artist": "Maki Otsuki", "kind": "ED",
                       "episodeRange": "1-30", "actorName": "남의 이름"}""")
                  .exchange())
          .hasStatusOk();

      ArgumentCaptor<RegisterSongCommand> captor =
          ArgumentCaptor.forClass(RegisterSongCommand.class);
      then(songService).should().registerSong(captor.capture());
      assertThat(captor.getValue().title()).isEqualTo("Memories");
      assertThat(captor.getValue().artist()).isEqualTo("Maki Otsuki");
      assertThat(captor.getValue().kind()).isEqualTo("ED");
      assertThat(captor.getValue().episodeRange()).isEqualTo("1-30");
      assertThat(captor.getValue().actorName()).as("등재자 이름은 세션에서 온다").isEqualTo(ACCOUNT_ID);
    }
  }

  @Nested
  @DisplayName("후보 승인·반려")
  class Judgments {

    @Test
    @DisplayName("승인은 바디 없이 링크를 지목한다")
    void approveTargetsLinkWithoutBody() {
      assertThat(
              mvc.post()
                  .uri("/v1/anime/21/songs/links/{linkId}/approve", LINK_ID)
                  .session(authenticatedSession())
                  .exchange())
          .hasStatusOk();

      ArgumentCaptor<ApproveSongLinkCommand> captor =
          ArgumentCaptor.forClass(ApproveSongLinkCommand.class);
      then(songService).should().approve(captor.capture());
      assertThat(captor.getValue().animeId()).isEqualTo(21L);
      assertThat(captor.getValue().linkId()).isEqualTo(LINK_ID);
      assertThat(captor.getValue().actorName()).isEqualTo(ACCOUNT_ID);
    }

    @Test
    @DisplayName("반려도 같은 지목이고 사유를 받지 않는다")
    void rejectTargetsLinkWithoutReason() {
      assertThat(
              mvc.post()
                  .uri("/v1/anime/21/songs/links/{linkId}/reject", LINK_ID)
                  .session(authenticatedSession())
                  .exchange())
          .hasStatusOk();

      ArgumentCaptor<RejectSongLinkCommand> captor =
          ArgumentCaptor.forClass(RejectSongLinkCommand.class);
      then(songService).should().reject(captor.capture());
      assertThat(captor.getValue().linkId()).isEqualTo(LINK_ID);
      assertThat(captor.getValue().actorName()).isEqualTo(ACCOUNT_ID);
    }

    /** UUID 형식은 파라미터 타입이 진다 — 그 실패도 카탈로그 슬러그로 나가야 화면 분기가 산다(§3 검증 규칙). */
    @Test
    @DisplayName("UUID가 아닌 링크 식별자는 400 invalid-request다")
    void rejectsMalformedLinkId() {
      assertThat(
              mvc.post()
                  .uri("/v1/anime/21/songs/links/not-a-uuid/approve")
                  .session(authenticatedSession())
                  .exchange())
          .hasStatus(HttpStatus.BAD_REQUEST)
          .bodyJson()
          .isLenientlyEqualTo(
              """
              {"type": "invalid-request"}""");

      then(songService).should(never()).approve(any());
    }
  }

  @Nested
  @DisplayName("수기 등록과 회수")
  class SlotOperations {

    /** 곡 키가 콜론을 품는다 — 경로 세그먼트가 그 값을 온전히 나르는지 확인할 수 있는 자리가 여기뿐이다. */
    @Test
    @DisplayName("수기 등록은 콜론 품은 곡 키와 플랫폼을 경로로, 주소를 본문으로 나른다")
    void manualLinkCarriesSlotFromPath() {
      assertThat(
              mvc.put()
                  .uri("/v1/anime/21/songs/{songKey}/links/{platform}", SONG_KEY, "youtube")
                  .session(authenticatedSession())
                  .contentType(MediaType.APPLICATION_JSON)
                  .content(
                      """
                      {"url": "https://youtu.be/4Vk0LItAhwI"}""")
                  .exchange())
          .hasStatusOk();

      ArgumentCaptor<RegisterManualSongLinkCommand> captor =
          ArgumentCaptor.forClass(RegisterManualSongLinkCommand.class);
      then(songService).should().registerManualLink(captor.capture());
      assertThat(captor.getValue().songKey()).isEqualTo(SONG_KEY);
      assertThat(captor.getValue().platform()).isEqualTo("youtube");
      assertThat(captor.getValue().url()).isEqualTo("https://youtu.be/4Vk0LItAhwI");
      assertThat(captor.getValue().actorName()).isEqualTo(ACCOUNT_ID);
    }

    @Test
    @DisplayName("회수는 바디 없이 자리를 지목한다")
    void cancelTargetsSlotWithoutBody() {
      assertThat(
              mvc.delete()
                  .uri(
                      "/v1/anime/21/songs/{songKey}/links/{platform}/commands", SONG_KEY, "spotify")
                  .session(authenticatedSession())
                  .exchange())
          .hasStatusOk();

      ArgumentCaptor<CancelSlotJudgmentsCommand> captor =
          ArgumentCaptor.forClass(CancelSlotJudgmentsCommand.class);
      then(songService).should().cancelSlotJudgments(captor.capture());
      assertThat(captor.getValue().songKey()).isEqualTo(SONG_KEY);
      assertThat(captor.getValue().platform()).isEqualTo("spotify");
      assertThat(captor.getValue().actorName()).isEqualTo(ACCOUNT_ID);
    }
  }

  @Nested
  @DisplayName("곡 목록과 재확인")
  class ListAndVerification {

    /** 조립 결과가 응답 형태(자리 2개 고정·pending 접힘)로 그대로 옮겨지는 배선만 본다 — 조립 자체는 service 단위·통합 테스트 몫이다. */
    @Test
    @DisplayName("곡 목록은 곡 행·자리·링크를 한 응답으로 싣는다")
    void carriesAssembledList() {
      given(songService.listSongs(21L))
          .willReturn(
              new SongListResult(
                  List.of(
                      new SongListResult.SongRow(
                          21L,
                          "Memories",
                          "ED",
                          "Maki Otsuki",
                          1,
                          30,
                          "1-30",
                          "collected",
                          null,
                          null,
                          SONG_KEY,
                          new SongListResult.Slots(
                              new SongListResult.Slot(
                                  List.of(), new SongListResult.Pending("song_link_confirm", null)),
                              new SongListResult.Slot(List.of(), null))))));

      assertThat(mvc.get().uri("/v1/anime/21/songs").session(authenticatedSession()).exchange())
          .hasStatusOk()
          .bodyJson()
          .extractingPath("$.items[0]")
          .satisfies(
              row -> {
                assertThat(row)
                    .asInstanceOf(org.assertj.core.api.InstanceOfAssertFactories.MAP)
                    .containsEntry("songKey", SONG_KEY)
                    .containsEntry("title", "Memories");
              });
      assertThat(mvc.get().uri("/v1/anime/21/songs").session(authenticatedSession()).exchange())
          .bodyJson()
          .extractingPath("$.items[0].slots.youtube.pending.commandType")
          .isEqualTo("song_link_confirm");
    }

    /** 재설정 일수는 서버가 정한다 — 본문 자체를 받지 않는 경로다(SPEC §2). */
    @Test
    @DisplayName("재확인 기록은 바디 없이 링크를 지목하고 수행자는 세션에서 온다")
    void recordsVerificationWithSessionActor() {
      assertThat(
              mvc.post()
                  .uri("/v1/anime/21/songs/links/{linkId}/verification", LINK_ID)
                  .session(authenticatedSession())
                  .exchange())
          .hasStatusOk();

      ArgumentCaptor<RecordSongLinkVerificationCommand> captor =
          ArgumentCaptor.forClass(RecordSongLinkVerificationCommand.class);
      then(songService).should().recordVerification(captor.capture());
      assertThat(captor.getValue().animeId()).isEqualTo(21L);
      assertThat(captor.getValue().linkId()).isEqualTo(LINK_ID);
      assertThat(captor.getValue().actorName()).isEqualTo(ACCOUNT_ID);
    }
  }

  /** 인증 없는 호출은 인터셉터가 막는다 — 계약까지 가지 않는다. */
  @Test
  @DisplayName("세션이 없으면 401이고 service를 부르지 않는다")
  void rejectsUnauthenticatedWrite() {
    assertThat(
            mvc.put()
                .uri("/v1/anime/21/songs")
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    """
                    {"title": "Memories", "kind": "ED", "episodeRange": "1-30"}""")
                .exchange())
        .hasStatus(HttpStatus.UNAUTHORIZED);

    then(songService).should(never()).registerSong(any());
  }
}
