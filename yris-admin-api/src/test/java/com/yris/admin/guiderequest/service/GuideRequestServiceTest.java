package com.yris.admin.guiderequest.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.verifyNoInteractions;

import com.yris.admin.common.asset.AssetUrlAssembler;
import com.yris.admin.common.exception.ErrorCode;
import com.yris.admin.crossdb.core.entity.AnimePublishStatus;
import com.yris.admin.crossdb.core.repository.GuideRequestRepository;
import com.yris.admin.crossdb.core.repository.GuideRequestRepository.AnimeSummaryRow;
import com.yris.admin.crossdb.core.repository.GuideRequestRepository.RequestCountRow;
import com.yris.admin.guiderequest.dto.interdomain.query.GuideRequestListQuery;
import com.yris.admin.guiderequest.dto.interdomain.result.GuideRequestItemResult;
import com.yris.admin.guiderequest.exception.GuideRequestException;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class GuideRequestServiceTest {

  private static final Instant BASE = Instant.parse("2026-10-16T00:00:00Z");

  @Mock private GuideRequestRepository repository;
  @Mock private PublishedCeilingReader ceilingReader;

  private GuideRequestService service;

  @BeforeEach
  void setUp() {
    service =
        new GuideRequestService(
            repository, ceilingReader, new AssetUrlAssembler("https://asset.yris.live"));
  }

  @Test
  @DisplayName("기본값은 준비 중만·요청 많은 순이고, 수가 같으면 최근 요청이 앞이다")
  void defaultsToPreparingByCount() {
    given(repository.countByAnime())
        .willReturn(
            List.of(
                count(1, 3, 1, BASE),
                count(2, 5, 2, BASE),
                count(3, 3, 3, BASE.plusSeconds(60)),
                count(4, 9, 9, BASE)));
    given(repository.findAnimeSummaries(any(), any()))
        .willReturn(
            List.of(
                summary(1, "하나", null, null),
                summary(2, "둘", null, 1),
                summary(3, "셋", null, 1),
                summary(4, "넷", null, 1)));
    // 4번만 게시 상한 이내에 공개 회차가 있다.
    given(ceilingReader.read(any()))
        .willReturn(
            Map.of(
                1L, Optional.of(10),
                2L, Optional.empty(),
                3L, Optional.of(0),
                4L, Optional.of(1)));

    List<GuideRequestItemResult> items =
        service.list(new GuideRequestListQuery(null, null)).items();

    assertThat(items).extracting(GuideRequestItemResult::animeId).containsExactly(2L, 3L, 1L);
    assertThat(items).extracting(GuideRequestItemResult::guideStatus).containsOnly("preparing");
  }

  @Test
  @DisplayName("전체·최근 순 — 게시 상한 이내 공개 회차가 있으면 published, 상한 조회에 실패한 작품은 preparing")
  void listsAllByRecentWithStatus() {
    given(repository.countByAnime())
        .willReturn(
            List.of(
                count(1, 9, 4, BASE),
                count(2, 1, 1, BASE.plusSeconds(120)),
                count(3, 2, 0, BASE.plusSeconds(60))));
    given(repository.findAnimeSummaries(List.of(1L, 2L, 3L), AnimePublishStatus.opened))
        .willReturn(
            List.of(
                summary(1, "하나", "covers/a.jpg", 3),
                summary(2, " ", null, 1),
                summary(3, "셋", null, 1)));
    // 3번은 상한 조회에 실패해 맵에 없다.
    given(ceilingReader.read(any())).willReturn(Map.of(1L, Optional.of(3), 2L, Optional.of(5)));

    List<GuideRequestItemResult> items =
        service.list(new GuideRequestListQuery("all", "recent")).items();

    assertThat(items).extracting(GuideRequestItemResult::animeId).containsExactly(2L, 3L, 1L);
    assertThat(items)
        .extracting(GuideRequestItemResult::guideStatus)
        .containsExactly("published", "preparing", "published");
    GuideRequestItemResult first = items.getFirst();
    assertThat(first.titleKo()).isNull();
    assertThat(first.coverAssetUrl()).isNull();
    GuideRequestItemResult last = items.getLast();
    assertThat(last.coverAssetUrl()).isEqualTo("https://asset.yris.live/covers/a.jpg");
    assertThat(last.memberCount()).isEqualTo(4);
    assertThat(last.visitorCount()).isEqualTo(5);
  }

  @Test
  @DisplayName("요청이 없으면 빈 목록이고 작품·상한 조회를 하지 않는다")
  void emptyWithoutRequests() {
    given(repository.countByAnime()).willReturn(List.of());

    assertThat(service.list(new GuideRequestListQuery("all", "count")).items()).isEmpty();
    verifyNoInteractions(ceilingReader);
  }

  @Test
  @DisplayName("어휘 밖 상태·정렬은 invalid-query다")
  void rejectsUnknownValues() {
    GuideRequestException status =
        catchThrowableOfType(
            GuideRequestException.class,
            () -> service.list(new GuideRequestListQuery("published", null)));
    GuideRequestException sort =
        catchThrowableOfType(
            GuideRequestException.class,
            () -> service.list(new GuideRequestListQuery(null, "name")));

    assertThat(status.getErrorCode()).isEqualTo(ErrorCode.INVALID_QUERY);
    assertThat(sort.getErrorCode()).isEqualTo(ErrorCode.INVALID_QUERY);
    verifyNoInteractions(repository);
  }

  private static RequestCountRow count(long animeId, long total, long member, Instant last) {
    return new CountRow(animeId, total, member, total - member, last);
  }

  private static AnimeSummaryRow summary(
      long animeId, String titleKo, String coverKey, Integer firstOpened) {
    return new SummaryRow(animeId, titleKo, coverKey, firstOpened);
  }

  private record CountRow(
      long getAnimeId,
      long getTotalCount,
      long getMemberCount,
      long getVisitorCount,
      Instant getLastRequestedAt)
      implements RequestCountRow {}

  private record SummaryRow(
      long getAnimeId,
      String getTitleKo,
      String getCoverAssetKey,
      Integer getFirstOpenedAbsoluteNumber)
      implements AnimeSummaryRow {}
}
