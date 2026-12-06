package com.yris.admin.anime.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import com.yris.admin.anime.dto.interdomain.command.UploadCoverCommand;
import com.yris.admin.anime.dto.interdomain.result.TmdbPostersResult;
import com.yris.admin.anime.exception.AnimeException;
import com.yris.admin.common.exception.ErrorCode;
import com.yris.admin.common.guidepage.GuidePageCache;
import com.yris.admin.common.image.ImageStore;
import com.yris.admin.common.image.ImageStoreException;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * TMDB 포스터 목록(SPEC-FDH-135-cover 케이스 7~9) — 거르기·순서·주소, 등록 없음, TMDB 실패. 업로드 뒤 가이드 페이지 캐시 지우기도 여기서
 * 본다.
 */
class AnimeCoverServiceTest {

  /** PNG 서명 8바이트 — 형식 판정만 통과하면 된다. */
  private static final byte[] PNG = {(byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1A, '\n'};

  private final OnboardingContractGateway gateway = mock(OnboardingContractGateway.class);
  private final TmdbCandidateProvider tmdb = mock(TmdbCandidateProvider.class);
  private final AnimeRecordWriter animeRecordWriter = mock(AnimeRecordWriter.class);
  private final ImageStore imageStore = mock(ImageStore.class);
  private final GuidePageCache guidePageCache = mock(GuidePageCache.class);
  private AnimeCoverService service;

  @BeforeEach
  void setUp() {
    service =
        new AnimeCoverService(
            animeRecordWriter, imageStore, gateway, tmdb, "https://cdn.example", guidePageCache);
  }

  @Test
  @DisplayName("커버 키를 기록하면 그 작품의 가이드 페이지 캐시를 지운다")
  void uploadInvalidatesGuidePages() {
    given(animeRecordWriter.exists(7L)).willReturn(true);
    given(imageStore.put(anyString(), any(), anyString())).willReturn("cover/7/cover-abc.png");

    service.upload(new UploadCoverCommand(7L, PNG));

    verify(animeRecordWriter).attachCover(7L, "cover/7/cover-abc.png");
    verify(guidePageCache).invalidate(7L);
  }

  @Test
  @DisplayName("업로드가 실패해 이전 커버가 그대로면 캐시를 지우지 않는다")
  void failedUploadLeavesTheCacheAlone() {
    given(animeRecordWriter.exists(7L)).willReturn(true);
    given(imageStore.put(anyString(), any(), anyString()))
        .willThrow(new ImageStoreException("저장소 닿지 않음", new RuntimeException()));

    assertThatThrownBy(() -> service.upload(new UploadCoverCommand(7L, PNG)))
        .isInstanceOf(AnimeException.class);

    verifyNoInteractions(guidePageCache);
  }

  @Test
  @DisplayName("케이스 7 — 언어 없는 포스터만 TMDB 순서로, 대표 포스터가 첫 자리 · 원본 original · 썸네일 w342")
  void keepsNeutralPostersWithRepresentativeFirst() {
    given(gateway.findActiveRegistrationTmdbId(7L)).willReturn(Optional.of(37_854L));
    given(tmdb.fetchPosters(37_854L))
        .willReturn(
            new TmdbCandidateProvider.Posters(
                "/c.jpg",
                List.of(
                    new TmdbCandidateProvider.PosterImage("/a.jpg", 1000, 1500, "ko"),
                    new TmdbCandidateProvider.PosterImage("/b.jpg", 1000, 1500, null),
                    new TmdbCandidateProvider.PosterImage("/c.jpg", 2000, 3000, null),
                    new TmdbCandidateProvider.PosterImage("/d.jpg", 1000, 1500, "en"))));

    TmdbPostersResult result = service.tmdbPosters(7L);

    assertThat(result.posters())
        .extracting(TmdbPostersResult.Poster::filePath)
        .containsExactly("/c.jpg", "/b.jpg");
    assertThat(result.posters().getFirst())
        .isEqualTo(
            new TmdbPostersResult.Poster(
                "/c.jpg",
                2000,
                3000,
                "https://image.tmdb.org/t/p/original/c.jpg",
                "https://image.tmdb.org/t/p/w342/c.jpg"));
  }

  @Test
  @DisplayName("대표 포스터가 언어 있는 것이면 순서를 바꾸지 않는다")
  void keepsTmdbOrderWhenRepresentativeIsLocalized() {
    given(gateway.findActiveRegistrationTmdbId(7L)).willReturn(Optional.of(37_854L));
    given(tmdb.fetchPosters(37_854L))
        .willReturn(
            new TmdbCandidateProvider.Posters(
                "/a.jpg",
                List.of(
                    new TmdbCandidateProvider.PosterImage("/a.jpg", 1000, 1500, "ko"),
                    new TmdbCandidateProvider.PosterImage("/b.jpg", 1000, 1500, null),
                    new TmdbCandidateProvider.PosterImage("/c.jpg", 1000, 1500, null))));

    assertThat(service.tmdbPosters(7L).posters())
        .extracting(TmdbPostersResult.Poster::filePath)
        .containsExactly("/b.jpg", "/c.jpg");
  }

  @Test
  @DisplayName("케이스 8 — 등록 설정이 없거나 철회됐으면 빈 목록이고 TMDB를 부르지 않는다")
  void returnsEmptyWithoutRegistration() {
    given(gateway.findActiveRegistrationTmdbId(7L)).willReturn(Optional.empty());

    assertThat(service.tmdbPosters(7L).posters()).isEmpty();
    verifyNoInteractions(tmdb);
  }

  @Test
  @DisplayName("케이스 9 — TMDB 실패는 502 tmdb-unavailable")
  void foldsTmdbFailure() {
    given(gateway.findActiveRegistrationTmdbId(7L)).willReturn(Optional.of(37_854L));
    given(tmdb.fetchPosters(37_854L)).willThrow(new IllegalStateException("404 Not Found"));

    assertThatThrownBy(() -> service.tmdbPosters(7L))
        .isInstanceOfSatisfying(
            AnimeException.class,
            exception ->
                assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.TMDB_UNAVAILABLE));
  }
}
