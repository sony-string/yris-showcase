package com.yris.admin.song;

import static org.assertj.core.api.Assertions.assertThat;

import com.yris.admin.song.dto.interdomain.command.ApproveSongLinkCommand;
import com.yris.admin.song.dto.interdomain.result.SongListResult;
import com.yris.admin.song.service.SongContractGateway;
import com.yris.admin.song.service.SongService;
import com.yris.admin.testsupport.PostgresSpringBootTest;
import java.util.List;
import java.util.UUID;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * 곡 목록 조립을 <strong>실제 계약 뷰 위에서</strong> 돌린다(SPEC-FDH-141-api 케이스 1~7·9·27·29).
 *
 * <p>결합 키({@code song_key})의 원천이 활성 물질화 delta라는 것이 이 조립의 요체다(계약 개정 0162) — 뷰를 목으로 세우면 그 조인 자체가 확인되지
 * 않는다. 케이스 8(명령 조회 1회)과 26(미지 열거값 통과)은 단위 테스트가 진다 — 8은 호출 계수라 목이 정확하고, 26은 raw 테이블 CHECK가 어휘 밖 값의
 * 삽입 자체를 막아 여기서는 만들 수 없는 상태다.
 */
@PostgresSpringBootTest
class SongReadIT {

  private static final long ANIME_ID = 31L;

  private static final String MEMORIES_KEY = "31:music-releases:memories";

  private static final String WE_ARE_KEY = "31:music-releases:we-are";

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

  /** 실패 행이 사유 원값·자리 없음으로 함께 실려야 잔량 3갈래 계수의 재료가 선다(케이스 1). */
  @Test
  @DisplayName("곡과 등록 실패 항목이 전량 한 목록에 실리고 실패 행은 자리가 없다")
  void carriesSongsAndIssuesTogether() {
    materialize("Memories", MEMORIES_KEY, 1, 30, "1-30", 1);
    materialize("We Are!", WE_ARE_KEY, 1, 47, "1-47", 2);
    SongFixtures.insertIssue(
        guideGen(),
        ANIME_ID,
        "Sailing Day",
        "insert",
        "BUMP OF CHICKEN",
        "第1話",
        "music_range_unparsed");
    SongFixtures.insertIssue(guideGen(), ANIME_ID, "Utae!", "?", "", "sp1", "music_kind_unknown");
    SongFixtures.insertIssue(
        guideGen(), ANIME_ID, "Bink's Sake", "insert", "", "1000", "music_range_off_axis");

    List<SongListResult.SongRow> items = songService.listSongs(ANIME_ID).items();

    assertThat(items).hasSize(5);
    assertThat(items.stream().filter(row -> row.issue() != null))
        .hasSize(3)
        .allSatisfy(row -> assertThat(row.slots()).isNull());
    assertThat(items.stream().map(SongListResult.SongRow::issue).filter(issue -> issue != null))
        .containsExactlyInAnyOrder(
            "music_range_unparsed", "music_kind_unknown", "music_range_off_axis");
  }

  /** 원 표기와 저장값이 함께 실려야 파싱 결과 대조가 선다(케이스 2 — US-1.1). */
  @Test
  @DisplayName("쉼표 다구간 행은 원 표기와 접힌 통산 축이 함께 실린다")
  void carriesRawRangeAndParsedOrdinals() {
    materialize("Memories", MEMORIES_KEY, 1, 1000, "1-47, 1000", 1);

    SongListResult.SongRow row = songService.listSongs(ANIME_ID).items().get(0);

    assertThat(row.episodeRange()).isEqualTo("1-47, 1000");
    assertThat(row.startOrdinal()).isEqualTo(1);
    assertThat(row.endOrdinal()).isEqualTo(1000);
  }

  /** 두 뷰 모두 ORDER BY가 없어 순서는 서버가 확정한다(케이스 3 — ARCH §5). */
  @Test
  @DisplayName("실패 항목 머리(곡명순), 곡은 통산 오름차순에 곡명 동률 규칙이다")
  void ordersIssuesFirstThenSongs() {
    materialize("We Are!", WE_ARE_KEY, 1, 47, "1-47", 1);
    materialize("Memories", MEMORIES_KEY, 1, 30, "1-30", 2);
    materialize("Believe", "31:music-releases:believe", 48, 115, "48-115", 3);
    SongFixtures.insertIssue(guideGen(), ANIME_ID, "Utae!", "?", "", "sp1", "music_kind_unknown");
    SongFixtures.insertIssue(
        guideGen(), ANIME_ID, "Sailing Day", "insert", "", "第1話", "music_range_unparsed");

    List<SongListResult.SongRow> items = songService.listSongs(ANIME_ID).items();

    assertThat(items)
        .extracting(SongListResult.SongRow::title)
        .containsExactly("Sailing Day", "Utae!", "Memories", "We Are!", "Believe");
  }

  /** 자리 2개 고정 + 전 상태 통과 — 승인 조작 부재 판정의 재료가 전부 실린다(케이스 4 — SD-3). */
  @Test
  @DisplayName("자리 2개가 항상 서고 링크는 전 상태가 통과하며 빈 자리는 빈 배열이다")
  void standsTwoSlotsWithEveryStatus() {
    materialize("Memories", MEMORIES_KEY, 1, 30, "1-30", 1);
    insertLink(MEMORIES_KEY, "youtube", "approved", "https://www.youtube.com/watch?v=a1");
    insertLink(MEMORIES_KEY, "youtube", "candidate", "https://www.youtube.com/watch?v=a2");
    insertLink(MEMORIES_KEY, "youtube", "rejected", "https://www.youtube.com/watch?v=a3");
    insertLink(MEMORIES_KEY, "youtube", "removed", null);

    SongListResult.SongRow row = songService.listSongs(ANIME_ID).items().get(0);

    assertThat(row.slots().youtube().links())
        .extracting(SongListResult.Link::status)
        .containsExactlyInAnyOrder("approved", "candidate", "rejected", "removed");
    assertThat(row.slots().spotify().links()).isEmpty();
  }

  /** 점수 동률은 링크 식별자가 가른다 — 실행마다 순서가 흔들리면 화면 스냅숏이 흔들린다(케이스 5). */
  @Test
  @DisplayName("같은 자리의 링크는 점수 내림차순에 linkId 동률 규칙이다")
  void ordersLinksDeterministically() {
    materialize("Memories", MEMORIES_KEY, 1, 30, "1-30", 1);
    UUID first = insertLink(MEMORIES_KEY, "youtube", "candidate", "https://youtu.be/a");
    UUID second = insertLink(MEMORIES_KEY, "youtube", "candidate", "https://youtu.be/b");

    SongListResult.SongRow row = songService.listSongs(ANIME_ID).items().get(0);

    List<String> expected = List.of(first.toString(), second.toString()).stream().sorted().toList();
    assertThat(row.slots().youtube().links())
        .extracting(link -> link.linkId().toString())
        .containsExactlyElementsOf(expected);
  }

  /** 소화 대기가 행별로 접혀야 화면이 자리를 잠글 수 있다(케이스 6 — SD-11). */
  @Test
  @DisplayName("그 자리를 가리키는 미소화 명령이 pending으로 접힌다")
  void foldsOpenJudgmentIntoSlot() {
    materialize("Memories", MEMORIES_KEY, 1, 30, "1-30", 1);
    UUID linkId = insertLink(MEMORIES_KEY, "youtube", "candidate", "https://youtu.be/a");
    songService.approve(new ApproveSongLinkCommand(ANIME_ID, linkId, ACTOR));

    SongListResult.SongRow row = songService.listSongs(ANIME_ID).items().get(0);

    assertThat(row.slots().youtube().pending().commandType()).isEqualTo("song_link_confirm");
    assertThat(row.slots().youtube().pending().url()).isNull();
    assertThat(row.slots().spotify().pending()).isNull();
  }

  /** 다른 자리의 명령·소화분·취소분은 이 자리의 대기가 아니다(케이스 7 — SC-3). */
  @Test
  @DisplayName("다른 자리 명령·소화분·취소분은 셋 다 pending이 아니다")
  void isolatesCommandAxis() {
    materialize("Memories", MEMORIES_KEY, 1, 30, "1-30", 1);
    materialize("We Are!", WE_ARE_KEY, 1, 47, "1-47", 2);

    // ① 같은 곡 youtube 자리의 소화분 — 전량 스탬프이므로 open으로 남길 명령보다 먼저 만든다.
    UUID consumed = insertLink(MEMORIES_KEY, "youtube", "candidate", "https://youtu.be/a");
    songService.approve(new ApproveSongLinkCommand(ANIME_ID, consumed, ACTOR));
    SongFixtures.markCommandsFulfilled(guideGen());
    // ② 같은 곡 spotify 자리의 취소분.
    UUID cancelled =
        insertLink(
            MEMORIES_KEY, "spotify", "candidate", "https://open.spotify.com/track/y12345678901");
    songService.approve(new ApproveSongLinkCommand(ANIME_ID, cancelled, ACTOR));
    contractGateway
        .findOpenJudgments(ANIME_ID)
        .forEach(judgment -> contractGateway.cancelJudgment(judgment.commandId(), ACTOR));
    // ③ 다른 곡 자리의 미소화 명령 — 이것만 open으로 남는다.
    UUID other =
        insertLink(
            WE_ARE_KEY, "spotify", "candidate", "https://open.spotify.com/track/x12345678901");
    songService.approve(new ApproveSongLinkCommand(ANIME_ID, other, ACTOR));

    List<SongListResult.SongRow> items = songService.listSongs(ANIME_ID).items();
    SongListResult.SongRow memories =
        items.stream().filter(row -> row.title().equals("Memories")).findFirst().orElseThrow();
    SongListResult.SongRow weAre =
        items.stream().filter(row -> row.title().equals("We Are!")).findFirst().orElseThrow();

    assertThat(memories.slots().youtube().pending()).isNull();
    assertThat(memories.slots().spotify().pending()).isNull();
    assertThat(weAre.slots().spotify().pending()).isNotNull();
  }

  /** 작품 실존 판정은 탭바 몫이다 — 행 0건은 그냥 빈 목록이다(케이스 9). */
  @Test
  @DisplayName("행이 하나도 없으면 빈 목록이다")
  void returnsEmptyListForEmptyAnime() {
    assertThat(songService.listSongs(ANIME_ID).items()).isEmpty();
  }

  /** 결합 키가 계약에서 온다 — 곡명 재파생 없이 두 뷰가 이어진다(케이스 27 — SD-8). */
  @Test
  @DisplayName("곡 행과 링크 행이 songKey로 이어져 한 곡 행에 실린다")
  void joinsSongAndLinksByContractKey() {
    materialize("Memories", MEMORIES_KEY, 1, 30, "1-30", 1);
    materialize("We Are!", WE_ARE_KEY, 1, 47, "1-47", 2);
    insertLink(MEMORIES_KEY, "youtube", "candidate", "https://youtu.be/a");

    List<SongListResult.SongRow> items = songService.listSongs(ANIME_ID).items();

    SongListResult.SongRow memories =
        items.stream().filter(row -> row.title().equals("Memories")).findFirst().orElseThrow();
    SongListResult.SongRow weAre =
        items.stream().filter(row -> row.title().equals("We Are!")).findFirst().orElseThrow();
    assertThat(memories.songKey()).isEqualTo(MEMORIES_KEY);
    assertThat(memories.slots().youtube().links()).hasSize(1);
    assertThat(weAre.slots().youtube().links()).isEmpty();
  }

  /** 곡명 교정 직후 옛 키로 남은 링크가 여기 해당한다(케이스 29 — ARCH §7이 수용한 창). */
  @Test
  @DisplayName("곡 행 없는 옛 키의 링크는 응답에 실리지 않는다")
  void dropsOrphanLinks() {
    materialize("Memories", MEMORIES_KEY, 1, 30, "1-30", 1);
    insertLink("31:music-releases:old-title", "youtube", "candidate", "https://youtu.be/a");

    List<SongListResult.SongRow> items = songService.listSongs(ANIME_ID).items();

    assertThat(items).hasSize(1);
    assertThat(items.get(0).slots().youtube().links()).isEmpty();
    assertThat(items.get(0).slots().spotify().links()).isEmpty();
  }

  /** 실패 항목을 그 곡명으로 등재하면 물음(「무엇을 고쳐야 곡이 들어오나」)이 해소된다 — 계약 0164. */
  @Test
  @DisplayName("실패 항목의 곡명으로 곡이 서면 그 줄은 목록에서 사라진다")
  void hidesResolvedIssueRows() {
    SongFixtures.insertIssue(
        guideGen(), ANIME_ID, "Sailing Day", "insert", "", "第1話", "music_range_unparsed");
    SongFixtures.insertSong(guideGen(), ANIME_ID, "Sailing Day", "insert", "", 1, 47, "1-47");

    List<SongListResult.SongRow> items = songService.listSongs(ANIME_ID).items();

    assertThat(items).hasSize(1);
    assertThat(items.get(0).issue()).isNull();
    assertThat(items.get(0).slots()).isNotNull();
  }

  /** 물질화 전 곡(활성 delta 없음)은 결합 키가 없다 — 목록에서 사라지지 않고 빈 자리로 선다(SPEC §3). */
  @Test
  @DisplayName("물질화 전 곡은 songKey가 없고 빈 자리 2개로 선다")
  void standsUnmaterializedSongWithoutKey() {
    SongFixtures.insertSong(guideGen(), ANIME_ID, "Memories", "ED", "Maki Otsuki", 1, 30, "1-30");

    SongListResult.SongRow row = songService.listSongs(ANIME_ID).items().get(0);

    assertThat(row.songKey()).isNull();
    assertThat(row.slots().youtube().links()).isEmpty();
    assertThat(row.slots().spotify().links()).isEmpty();
  }

  /** 곡 자산 + 활성 delta 한 판 — 검수 뷰의 {@code song_key}가 서는 최소 상태다. */
  private void materialize(
      String title, String foldKey, int start, Integer end, String range, int ordinal) {
    SongFixtures.insertSong(guideGen(), ANIME_ID, title, "OP", "", start, end, range);
    SongFixtures.insertActiveMusicDelta(guideGen(), ANIME_ID, ordinal, foldKey, title);
  }

  private UUID insertLink(String songKey, String platform, String status, String url) {
    UUID linkId = UUID.randomUUID();
    SongFixtures.insertLink(guideGen(), linkId, ANIME_ID, songKey, "곡", platform, status, url);
    return linkId;
  }

  private JdbcClient guideGen() {
    return JdbcClient.create(guideGenDataSource);
  }
}
