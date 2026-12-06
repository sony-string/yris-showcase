package com.yris.admin.song;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.yris.admin.common.exception.ErrorCode;
import com.yris.admin.song.dto.interdomain.command.ApproveSongLinkCommand;
import com.yris.admin.song.dto.interdomain.command.CancelSlotJudgmentsCommand;
import com.yris.admin.song.dto.interdomain.command.RecordSongLinkVerificationCommand;
import com.yris.admin.song.dto.interdomain.command.RegisterManualSongLinkCommand;
import com.yris.admin.song.dto.interdomain.command.RegisterSongCommand;
import com.yris.admin.song.dto.interdomain.command.RejectSongLinkCommand;
import com.yris.admin.song.exception.SongException;
import com.yris.admin.song.service.SongContractGateway;
import com.yris.admin.song.service.SongService;
import com.yris.admin.testsupport.PostgresSpringBootTest;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * 쓰기 5종을 <strong>실제 계약 함수 위에서</strong> 돌린다(SPEC-FDH-141-api 케이스 10~23·25).
 *
 * <p>계약이 무엇을 받고 무엇을 거부하는지가 이 슬라이스의 경계 자체라, 함수를 목으로 세우면 확인되는 것이 없다. 선판정(부재·자리당 1건)이 계약 앞에서 제 사유로
 * 갈리는지와, 계약이 실제로 남긴 행(적재 명령·곡 자산)이 다음 조회에 실리는지를 함께 본다.
 *
 * <p>곡 목록 조립을 지나는 검증(케이스 1~9·27·29)은 {@link SongReadIT}에 있다.
 *
 * <p>수행자 이름은 인자로 직접 넘긴다 — 세션에서 꺼내는 것은 컨트롤러 몫이고 그 배선은 슬라이스 테스트가 본다.
 */
@PostgresSpringBootTest
class SongWriteIT {

  private static final long ANIME_ID = 21L;

  private static final String SONG_KEY = "21:music-releases:memories";

  private static final String ACTOR = "김민우";

  @Autowired private SongService songService;

  @Autowired private SongContractGateway contractGateway;

  @Autowired
  @Qualifier("guideGenDataSource")
  private DataSource guideGenDataSource;

  @AfterEach
  void clearPipelineTables() {
    SongFixtures.clear(guideGen());
  }

  @Nested
  @DisplayName("곡 저장 — 즉시 반영 층")
  class SongRegistration {

    /** 누르는 즉시 계약 표면에 앉는다 — 수기 유래와 등재자가 함께 남는다(케이스 10·25). */
    @Test
    @DisplayName("등재하면 manual 유래·행위자·해석된 회차 축이 곧바로 선다")
    void registersSongImmediately() {
      songService.registerSong(
          new RegisterSongCommand(
              ANIME_ID, "Binks' Sake", "Straw Hat Pirates", "insert", "380", ACTOR));

      Map<String, Object> row = songRow("Binks' Sake");
      assertThat(row.get("provenance")).isEqualTo("manual");
      assertThat(row.get("actor_name")).isEqualTo(ACTOR);
      assertThat(row.get("start_ordinal")).isEqualTo(380);
      assertThat(row.get("end_ordinal")).isEqualTo(380);
      assertThat(row.get("episode_range")).isEqualTo("380");
    }

    /** upsert라 실패 항목 수정·교정·등록이 한 표면이다(케이스 11) — 실패 항목의 곡명 + 고친 종류가 곡 자산이 된다. */
    @Test
    @DisplayName("등록 실패 항목의 곡명으로 다시 부르면 그 곡이 자산으로 선다")
    void rescuesIssueRowWithSameCall() {
      SongFixtures.insertIssue(
          guideGen(), ANIME_ID, "Memories", "エンディング", "Maki Otsuki", "1-30", "music_kind_unknown");

      songService.registerSong(
          new RegisterSongCommand(ANIME_ID, "Memories", "Maki Otsuki", "ED", "1-30", ACTOR));

      assertThat(songRow("Memories").get("provenance")).isEqualTo("manual");
    }

    /** 다구간 원 표기와 해석 결과가 함께 남는다 — 화면의 두 축 표시(케이스 2)의 재료다. */
    @Test
    @DisplayName("쉼표 다구간은 최소 시작·최대 끝으로 접히고 원 표기가 보존된다")
    void foldsMultiSegmentRange() {
      songService.registerSong(
          new RegisterSongCommand(
              ANIME_ID, "We Are!", "Hiroshi Kitadani", "OP", "1-47, 1000", ACTOR));

      Map<String, Object> row = songRow("We Are!");
      assertThat(row.get("start_ordinal")).isEqualTo(1);
      assertThat(row.get("end_ordinal")).isEqualTo(1000);
      assertThat(row.get("episode_range")).isEqualTo("1-47, 1000");
    }

    /** 형태의 최종 검증은 계약 SQL이다(케이스 14) — 거부 문면(받는 형태 안내)이 그대로 나른다. */
    @Test
    @DisplayName("계약이 회차 범위 형태를 거부하면 contract-rejected에 계약 문면이 실린다")
    void mapsRangeRejectionWithContractMessage() {
      assertThatThrownBy(
              () ->
                  songService.registerSong(
                      new RegisterSongCommand(ANIME_ID, "Memories", "", "ED", "第1話～第47話", ACTOR)))
          .isInstanceOf(SongException.class)
          .hasMessageContaining("회차 범위 해석 불가")
          .extracting(exception -> ((SongException) exception).getErrorCode())
          .isEqualTo(ErrorCode.CONTRACT_REJECTED);
      assertThat(songCount()).isZero();
    }
  }

  @Nested
  @DisplayName("링크 판정 — 명령 적재 층")
  class LinkJudgments {

    /** 승인은 {@code {link_id}} 대상·교정값 없음으로 적재된다(케이스 15). */
    @Test
    @DisplayName("승인을 적재하면 확정 명령 한 건이 자리를 가리키고 선다")
    void enqueuesApproval() {
      UUID linkId = candidateLink("youtube");

      songService.approve(new ApproveSongLinkCommand(ANIME_ID, linkId, ACTOR));

      Map<String, Object> command = singleCommand();
      assertThat(command.get("command_type")).isEqualTo("song_link_confirm");
      assertThat(command.get("target_key").toString()).contains(linkId.toString());
      assertThat(command.get("correction")).isNull();
      assertThat(command.get("actor_name")).isEqualTo(ACTOR);
      assertThat(openJudgments())
          .singleElement()
          .satisfies(pending -> assertThat(pending.targets(SONG_KEY, "youtube")).isTrue());
    }

    /** 반려는 사유 없이 간다(케이스 16 — SD-5). */
    @Test
    @DisplayName("반려를 적재하면 reason이 NULL로 남는다")
    void enqueuesRejectionWithoutReason() {
      UUID linkId = candidateLink("youtube");

      songService.reject(new RejectSongLinkCommand(ANIME_ID, linkId, ACTOR));

      Map<String, Object> command = singleCommand();
      assertThat(command.get("command_type")).isEqualTo("song_link_reject");
      assertThat(command.get("reason")).isNull();
    }

    /** 겹쳐 쌓이면 소화 순서가 결과를 정한다(케이스 17) — 승인 재적재와 수기 재적재가 같은 방어에 걸린다. */
    @Test
    @DisplayName("미소화 판정이 걸린 자리의 재적재는 judgment-pending으로 거절하고 명령은 1건 유지된다")
    void guardsSlotAgainstSecondJudgment() {
      UUID linkId = candidateLink("youtube");
      songService.approve(new ApproveSongLinkCommand(ANIME_ID, linkId, ACTOR));

      assertThatThrownBy(
              () -> songService.reject(new RejectSongLinkCommand(ANIME_ID, linkId, ACTOR)))
          .isInstanceOf(SongException.class)
          .extracting(exception -> ((SongException) exception).getErrorCode())
          .isEqualTo(ErrorCode.JUDGMENT_PENDING);
      materializeMemories();
      assertThatThrownBy(
              () ->
                  songService.registerManualLink(
                      new RegisterManualSongLinkCommand(
                          ANIME_ID, SONG_KEY, "youtube", "https://youtu.be/abc", ACTOR)))
          .isInstanceOf(SongException.class)
          .extracting(exception -> ((SongException) exception).getErrorCode())
          .isEqualTo(ErrorCode.JUDGMENT_PENDING);
      assertThat(commandCount()).isEqualTo(1);
    }

    /** 다른 자리(같은 곡의 반대 플랫폼)는 방어 밖이다 — 자리 격리. */
    @Test
    @DisplayName("같은 곡의 다른 플랫폼 자리는 따로 적재된다")
    void isolatesSlotsByPlatform() {
      UUID youtube = candidateLink("youtube");
      UUID spotify =
          insertCandidate("spotify", "https://open.spotify.com/track/12MSmLSGPWulxOPvYBy5Ss");
      songService.approve(new ApproveSongLinkCommand(ANIME_ID, youtube, ACTOR));

      songService.approve(new ApproveSongLinkCommand(ANIME_ID, spotify, ACTOR));

      assertThat(commandCount()).isEqualTo(2);
    }

    /** 수기 신규는 자리 좌표 + 교정값 {@code {url}}로 적재된다(케이스 18). */
    @Test
    @DisplayName("빈 자리의 수기 등록은 자리 좌표와 주소를 싣는다")
    void enqueuesManualLink() {
      materializeMemories();
      songService.registerManualLink(
          new RegisterManualSongLinkCommand(
              ANIME_ID, SONG_KEY, "youtube", "https://youtu.be/4Vk0LItAhwI", ACTOR));

      Map<String, Object> command = singleCommand();
      assertThat(command.get("command_type")).isEqualTo("song_link_confirm");
      assertThat(command.get("target_key").toString())
          .contains(SONG_KEY)
          .contains("youtube")
          .contains(String.valueOf(ANIME_ID));
      assertThat(command.get("correction").toString()).contains("https://youtu.be/4Vk0LItAhwI");
    }

    /** 부재는 계약 앞에서 404다(케이스 20) — 계약 거부(«규칙이 갈렸다»)로 새지 않는다. */
    @Test
    @DisplayName("없는 링크의 승인·반려는 not-found이고 명령이 쌓이지 않는다")
    void rejectsJudgmentOnMissingLink() {
      UUID missing = UUID.randomUUID();

      assertThatThrownBy(
              () -> songService.approve(new ApproveSongLinkCommand(ANIME_ID, missing, ACTOR)))
          .isInstanceOf(SongException.class)
          .extracting(exception -> ((SongException) exception).getErrorCode())
          .isEqualTo(ErrorCode.NOT_FOUND);
      assertThatThrownBy(
              () -> songService.reject(new RejectSongLinkCommand(ANIME_ID, missing, ACTOR)))
          .isInstanceOf(SongException.class)
          .extracting(exception -> ((SongException) exception).getErrorCode())
          .isEqualTo(ErrorCode.NOT_FOUND);
      assertThat(commandCount()).isZero();
    }
  }

  @Nested
  @DisplayName("미소화 명령 회수")
  class JudgmentCancellation {

    /** 하나만 취소하면 대기가 풀리지 않는다(케이스 21) — 경합 창의 잔재 2건을 한 회수가 걷는다. */
    @Test
    @DisplayName("그 자리의 미소화 명령 전량을 취소하고 대기가 풀린다")
    void cancelsEveryJudgmentOnSlot() {
      UUID linkId = candidateLink("youtube");
      contractGateway.enqueueApprove(linkId, ACTOR);
      contractGateway.enqueueManualLink(
          ANIME_ID, SONG_KEY, "youtube", "https://youtu.be/abc", ACTOR);

      songService.cancelSlotJudgments(
          new CancelSlotJudgmentsCommand(ANIME_ID, SONG_KEY, "youtube", ACTOR));

      assertThat(openJudgments()).isEmpty();
      assertThat(canceledCount()).isEqualTo(2);
    }

    /** 이미 소화됐거나 이미 취소된 자리다(케이스 22). */
    @Test
    @DisplayName("미소화 명령이 없으면 command-consumed로 거절한다")
    void rejectsCancelWithoutOpenJudgment() {
      assertThatThrownBy(
              () ->
                  songService.cancelSlotJudgments(
                      new CancelSlotJudgmentsCommand(ANIME_ID, SONG_KEY, "youtube", ACTOR)))
          .isInstanceOf(SongException.class)
          .extracting(exception -> ((SongException) exception).getErrorCode())
          .isEqualTo(ErrorCode.COMMAND_CONSUMED);
    }

    /** 취소 직전 파이프라인이 집어 간 경합(케이스 23) — 계약 거부 문면 대조가 5xx 대신 제 사유를 낸다. */
    @Test
    @DisplayName("취소와 소화가 경합하면 계약 거부 문면을 command-consumed로 옮긴다")
    void mapsConsumedRaceToCommandConsumed() {
      UUID linkId = candidateLink("youtube");
      contractGateway.enqueueApprove(linkId, ACTOR);
      UUID commandId = openJudgments().getFirst().commandId();
      SongFixtures.markCommandsFulfilled(guideGen());

      assertThatThrownBy(() -> contractGateway.cancelJudgment(commandId, ACTOR))
          .isInstanceOf(SongException.class)
          .extracting(exception -> ((SongException) exception).getErrorCode())
          .isEqualTo(ErrorCode.COMMAND_CONSUMED);
    }
  }

  @Nested
  @DisplayName("수동 재확인 기록")
  class Verification {

    /** 기록 = 확인 시각·기한 재설정 + 실패 마커 해소 + 확인자 각인이다(케이스 28 — SD-10, 계약 0163). */
    @Test
    @DisplayName("재확인을 기록하면 기한이 플랫폼 임계로 재설정되고 확인자가 남는다")
    void resetsDueAndStampsVerifier() {
      UUID linkId = candidateLink("youtube");
      guideGen()
          .sql(
              "UPDATE song_link SET verify_due_at = now() - interval '1 day', verify_failed = true")
          .update();

      songService.recordVerification(
          new RecordSongLinkVerificationCommand(ANIME_ID, linkId, ACTOR));

      Map<String, Object> row =
          guideGen()
              .sql(
                  """
                  SELECT last_verified_by, verify_failed,
                         verify_due_at > now() + interval '20 days' AS due_reset
                    FROM song_link WHERE link_id = :linkId
                  """)
              .param("linkId", linkId)
              .query()
              .singleRow();
      assertThat(row.get("last_verified_by")).isEqualTo(ACTOR);
      assertThat(row.get("verify_failed")).isEqualTo(false);
      assertThat(row.get("due_reset")).isEqualTo(true);
    }

    /** 부재는 계약 앞에서 404다(케이스 20의 재확인 갈래). */
    @Test
    @DisplayName("없는 링크의 재확인은 not-found다")
    void rejectsVerificationOnMissingLink() {
      assertThatThrownBy(
              () ->
                  songService.recordVerification(
                      new RecordSongLinkVerificationCommand(ANIME_ID, UUID.randomUUID(), ACTOR)))
          .isInstanceOf(SongException.class)
          .extracting(exception -> ((SongException) exception).getErrorCode())
          .isEqualTo(ErrorCode.NOT_FOUND);
    }
  }

  @Nested
  @DisplayName("수기 등록의 곡 실존 선판정")
  class ManualSongExistence {

    /** 경로의 곡 키가 그 작품의 곡 행과 일치해야 한다(SPEC §3) — 물질화 전 곡도 부재다. */
    @Test
    @DisplayName("물질화되지 않은 곡 키의 수기 등록은 not-found이고 명령이 쌓이지 않는다")
    void rejectsManualLinkBeforeMaterialization() {
      // 곡 자산은 있으나 활성 delta가 없다 — 검수 뷰의 song_key가 NULL이라 자리가 아직 없다.
      SongFixtures.insertSong(guideGen(), ANIME_ID, "Memories", "ED", "Maki Otsuki", 1, 30, "1-30");

      assertThatThrownBy(
              () ->
                  songService.registerManualLink(
                      new RegisterManualSongLinkCommand(
                          ANIME_ID, SONG_KEY, "youtube", "https://youtu.be/abc", ACTOR)))
          .isInstanceOf(SongException.class)
          .extracting(exception -> ((SongException) exception).getErrorCode())
          .isEqualTo(ErrorCode.NOT_FOUND);
      assertThat(commandCount()).isEqualTo(0);
    }
  }

  /** 곡 자산 + 활성 delta — 검수 뷰의 {@code song_key}가 서는 최소 상태다(수기 등록의 곡 실존 선판정이 이 키를 본다). */
  private void materializeMemories() {
    SongFixtures.insertSong(guideGen(), ANIME_ID, "Memories", "ED", "Maki Otsuki", 1, 30, "1-30");
    SongFixtures.insertActiveMusicDelta(guideGen(), ANIME_ID, 1, SONG_KEY, "Memories");
  }

  private UUID candidateLink(String platform) {
    return insertCandidate(platform, "https://www.youtube.com/watch?v=4Vk0LItAhwI");
  }

  private UUID insertCandidate(String platform, String url) {
    UUID linkId = UUID.randomUUID();
    SongFixtures.insertLink(
        guideGen(), linkId, ANIME_ID, SONG_KEY, "Memories", platform, "candidate", url);
    return linkId;
  }

  private List<SongContractGateway.PendingJudgment> openJudgments() {
    return contractGateway.findOpenJudgments(ANIME_ID);
  }

  private Map<String, Object> songRow(String title) {
    return guideGen()
        .sql(
            """
            SELECT provenance, actor_name, start_ordinal, end_ordinal, episode_range
              FROM anime_song WHERE anime_id = :animeId AND title = :title
            """)
        .param("animeId", ANIME_ID)
        .param("title", title)
        .query()
        .singleRow();
  }

  private Map<String, Object> singleCommand() {
    return guideGen()
        .sql(
            """
            SELECT command_type, target_key::text AS target_key, correction::text AS correction,
                   reason, actor_name
              FROM review_command
            """)
        .query()
        .singleRow();
  }

  private int songCount() {
    return guideGen().sql("SELECT count(*)::int FROM anime_song").query(Integer.class).single();
  }

  private int commandCount() {
    return guideGen().sql("SELECT count(*)::int FROM review_command").query(Integer.class).single();
  }

  private int canceledCount() {
    return guideGen()
        .sql("SELECT count(*)::int FROM review_command WHERE canceled_at IS NOT NULL")
        .query(Integer.class)
        .single();
  }

  private JdbcClient guideGen() {
    return JdbcClient.create(guideGenDataSource);
  }
}
