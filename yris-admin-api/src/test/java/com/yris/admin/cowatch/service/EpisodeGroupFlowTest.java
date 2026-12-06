package com.yris.admin.cowatch.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;

import com.yris.admin.common.config.NetflixProviderProperties;
import com.yris.admin.common.exception.ErrorCode;
import com.yris.admin.cowatch.dto.interdomain.command.RefreshTmdbCommand;
import com.yris.admin.cowatch.dto.interdomain.command.SelectEpisodeGroupCommand;
import com.yris.admin.cowatch.dto.interdomain.result.CowatchTitleResult;
import com.yris.admin.cowatch.dto.interdomain.result.TmdbRefreshResult;
import com.yris.admin.cowatch.exception.CowatchException;
import com.yris.admin.cowatch.service.CowatchTitleWriter.AppliedGroup;
import com.yris.admin.cowatch.service.CowatchTitleWriter.EpisodeGroupChangedException;
import com.yris.admin.cowatch.service.CowatchTitleWriter.TmdbRefreshOutcome;
import com.yris.admin.cowatch.service.TmdbTvClient.EpisodeGroup;
import com.yris.admin.cowatch.service.TmdbTvClient.GroupEpisode;
import com.yris.admin.cowatch.service.TmdbTvClient.GroupPart;
import com.yris.admin.cowatch.service.TmdbTvClient.Show;
import com.yris.admin.crossdb.cowatch.entity.CowatchTitle;
import com.yris.admin.crossdb.cowatch.entity.TitleKind;
import com.yris.admin.testsupport.MutableClock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import tools.jackson.databind.node.JsonNodeFactory;

/**
 * 그룹 흐름의 조립 — 다시 받기 중 그룹이 바뀌면 새 그룹만 다시 받아 한 번 더 합치고, 그룹 정하기는 TMDB 호출 전·후에 무엇으로 거르는가(SPEC §4 케이스
 * 200·201·202·215·217, §5.4).
 *
 * <p>쓰기 빈과 TMDB 클라이언트는 가짜다 — 병합 자체는 {@link TmdbMergeTest}, 실제 DB 쓰기는 통합 테스트가 본다.
 */
class EpisodeGroupFlowTest {

  private static final Instant NOW = Instant.parse("2026-10-12T03:00:00Z");
  private static final String GROUP_A = "679231eba8ce3489ceb57efc";
  private static final String GROUP_B = "64f988c1ffc9de00c4a24917";
  private static final Show SHOW =
      new Show(209_867L, "장송의 프리렌", "Frieren", "葬送のフリーレン", "ja", List.of(), 26);

  private final TmdbTvClient tmdb = mock(TmdbTvClient.class);
  private final CowatchTitleReader reader = mock(CowatchTitleReader.class);
  private final CowatchTitleWriter writer = mock(CowatchTitleWriter.class);
  private final CowatchAuditTrail auditTrail = mock(CowatchAuditTrail.class);

  private final CowatchCollectService service =
      new CowatchCollectService(
          tmdb,
          mock(WikidataClient.class),
          reader,
          writer,
          mock(CowatchAnimeReader.class),
          auditTrail,
          new NetflixProviderProperties("11111111-2222-3333-4444-555555555555", 103),
          new MutableClock(NOW));

  @Test
  @DisplayName("케이스 217 — 다시 받기가 TMDB를 받는 사이 그룹이 바뀌면 잠근 뒤 알고, 새 그룹만 다시 받아 한 번 더 합친다")
  void retriesWithTheNewGroup() {
    given(reader.snapshot(12L)).willReturn(snapshot(TitleKind.TV, GROUP_A));
    given(tmdb.fetchShow(eq(209_867L), any())).willReturn(SHOW);
    given(tmdb.fetchEpisodeGroup(eq(GROUP_A), any())).willReturn(Optional.of(group(GROUP_A)));
    given(tmdb.fetchEpisodeGroup(eq(GROUP_B), any())).willReturn(Optional.of(group(GROUP_B)));
    given(writer.refreshTmdb(eq(12L), eq(SHOW), any(), any(), any(), anyString()))
        .willThrow(new EpisodeGroupChangedException(GROUP_B))
        .willReturn(outcome());

    TmdbRefreshResult result = service.tmdbRefresh(new RefreshTmdbCommand(12L, "admin-example"));

    ArgumentCaptor<AppliedGroup> applied = ArgumentCaptor.forClass(AppliedGroup.class);
    then(writer)
        .should(times(2))
        .refreshTmdb(eq(12L), eq(SHOW), applied.capture(), any(), any(), anyString());
    assertThat(applied.getAllValues())
        .extracting(AppliedGroup::groupId)
        .containsExactly(GROUP_A, GROUP_B);
    then(tmdb).should(times(1)).fetchShow(eq(209_867L), any());
    assertThat(result.summary().added()).isEmpty();
    then(writer).should(never()).recordFailure(anyLong(), any(), any(), any(), any(), any());
  }

  @Test
  @DisplayName("케이스 202 — 저장된 그룹을 못 쓰게 되면 422 reason과 함께 lastError·실패 줄(reason 포함)을 남긴다")
  void recordsUnusableStoredGroup() {
    given(reader.snapshot(12L)).willReturn(snapshot(TitleKind.TV, GROUP_A));
    given(tmdb.fetchShow(eq(209_867L), any())).willReturn(SHOW);
    given(tmdb.fetchEpisodeGroup(eq(GROUP_A), any()))
        .willReturn(Optional.of(duplicated(GROUP_A, 209_867L)));
    given(writer.recordFailure(anyLong(), any(), any(), any(), any(), any())).willReturn("장송의 프리렌");

    assertThatThrownBy(() -> service.tmdbRefresh(new RefreshTmdbCommand(12L, "admin-example")))
        .isInstanceOfSatisfying(
            CowatchException.class,
            exception -> {
              assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.TMDB_EPISODE_GROUP_UNUSABLE);
              assertThat(exception.getProperties()).containsEntry("reason", "DUPLICATE_EPISODE");
            });
    then(writer)
        .should()
        .recordFailure(
            eq(12L), any(), eq("tmdb-episode-group-unusable"), any(), any(), eq("admin-example"));
    then(auditTrail)
        .should()
        .failed(
            eq("admin-example"),
            eq(CowatchAuditActions.TMDB_REFRESH),
            eq(12L),
            any(),
            eq("TMDB"),
            eq("tmdb-episode-group-unusable"),
            eq(Map.of("reason", "DUPLICATE_EPISODE")));
    then(writer).should(never()).refreshTmdb(anyLong(), any(), any(), any(), any(), anyString());
  }

  @Test
  @DisplayName("케이스 200·201 — 그룹 정하기: 다른 작품의 그룹은 404, 쓸 수 없는 그룹은 422 reason. 둘 다 쓰기·실패 기록 없음")
  void rejectsForeignAndUnusableGroups() {
    given(reader.snapshot(12L)).willReturn(snapshot(TitleKind.TV, null));
    given(tmdb.fetchShow(eq(209_867L), any())).willReturn(SHOW);
    given(tmdb.fetchEpisodeGroup(eq(GROUP_A), any()))
        .willReturn(Optional.of(duplicated(GROUP_A, 1L)));
    given(tmdb.fetchEpisodeGroup(eq(GROUP_B), any()))
        .willReturn(Optional.of(duplicated(GROUP_B, 209_867L)));

    assertThatThrownBy(() -> service.selectEpisodeGroup(select(GROUP_A)))
        .isInstanceOfSatisfying(
            CowatchException.class,
            exception ->
                assertThat(exception.getErrorCode())
                    .isEqualTo(ErrorCode.TMDB_EPISODE_GROUP_NOT_FOUND));
    assertThatThrownBy(() -> service.selectEpisodeGroup(select(GROUP_B)))
        .isInstanceOfSatisfying(
            CowatchException.class,
            exception -> {
              assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.TMDB_EPISODE_GROUP_UNUSABLE);
              assertThat(exception.getProperties()).containsEntry("reason", "DUPLICATE_EPISODE");
            });
    then(writer).should(never()).selectEpisodeGroup(anyLong(), any(), any(), any(), any(), any());
    then(writer).should(never()).recordFailure(anyLong(), any(), any(), any(), any(), any());
  }

  @Test
  @DisplayName("케이스 215 — 영화 작품의 그룹 후보·정하기는 TMDB를 부르기 전에 409 cowatch-title-is-movie")
  void rejectsMoviesBeforeCallingTmdb() {
    given(reader.snapshot(40L)).willReturn(snapshot(TitleKind.MOVIE, null));

    assertThatThrownBy(() -> service.tmdbEpisodeGroups(40L))
        .isInstanceOfSatisfying(
            CowatchException.class,
            exception ->
                assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.COWATCH_TITLE_IS_MOVIE));
    assertThatThrownBy(
            () ->
                service.selectEpisodeGroup(
                    new SelectEpisodeGroupCommand(
                        40L, JsonNodeFactory.instance.stringNode(GROUP_A), "admin-example")))
        .isInstanceOfSatisfying(
            CowatchException.class,
            exception ->
                assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.COWATCH_TITLE_IS_MOVIE));
    then(tmdb).shouldHaveNoInteractions();
  }

  private static SelectEpisodeGroupCommand select(String groupId) {
    return new SelectEpisodeGroupCommand(
        12L, JsonNodeFactory.instance.stringNode(groupId), "admin-example");
  }

  private static CowatchTitleReader.Snapshot snapshot(TitleKind kind, String groupId) {
    CowatchTitle title =
        CowatchTitle.collected(
            kind, kind == TitleKind.MOVIE ? 12_429L : 209_867L, "작품", null, 0, NOW, "admin-example");
    org.springframework.test.util.ReflectionTestUtils.setField(
        title, "id", kind == TitleKind.MOVIE ? 40L : 12L);
    title.changeEpisodeGroup(groupId, groupId == null ? null : "group " + groupId);
    return new CowatchTitleReader.Snapshot(title, List.of(), List.of(), List.of(), List.of());
  }

  private static EpisodeGroup group(String groupId) {
    return TmdbGroupFixtures.group(groupId, new int[] {1, 1, 1, 28}, new int[] {2, 1, 29, 38});
  }

  /** 한 회차가 두 묶음에 든 그룹 — 회차 {@code show_id}로 소속 작품을 정한다. */
  private static EpisodeGroup duplicated(String groupId, long showId) {
    return new EpisodeGroup(
        groupId,
        "dup",
        6,
        List.of(
            new GroupPart(1, List.of(new GroupEpisode(1, 1, 0, showId))),
            new GroupPart(2, List.of(new GroupEpisode(1, 1, 0, showId)))));
  }

  private static TmdbRefreshOutcome outcome() {
    CowatchTitleResult result =
        new CowatchTitleResult(
            12L,
            209_867L,
            "TV",
            "장송의 프리렌",
            null,
            null,
            null,
            "OK",
            false,
            0,
            false,
            NOW,
            "admin-example",
            null,
            List.of(),
            List.of(),
            List.of(),
            null,
            new CowatchTitleResult.EpisodeGroup(GROUP_B, "group " + GROUP_B),
            List.of());
    return new TmdbRefreshOutcome(
        result,
        "장송의 프리렌",
        new TmdbRefreshResult.Summary(List.of(), List.of(), List.of()),
        Map.of());
  }
}
