package com.yris.admin.anime.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;

import com.yris.admin.anime.dto.interdomain.command.SaveAnimeTitlesCommand;
import com.yris.admin.anime.dto.interdomain.result.AnimePresentationResult;
import com.yris.admin.anime.exception.AnimeException;
import com.yris.admin.anime.service.AnimeRecordWriter.StoredPresentation;
import com.yris.admin.animemeta.dto.interdomain.command.CorrectAnimeTitleCommand;
import com.yris.admin.animemeta.exception.AnimeMetaException;
import com.yris.admin.animemeta.service.AnimeMetaService;
import com.yris.admin.common.asset.AssetUrlAssembler;
import com.yris.admin.common.exception.ErrorCode;
import com.yris.admin.common.guidepage.GuidePageCache;
import com.yris.admin.crossdb.guidegen.entity.AnimeMetaView;
import com.yris.admin.crossdb.guidegen.repository.AnimeMetaViewRepository;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.mockito.Mockito;

/** 편집 화면 표시 정보와 작품 제목 저장 — 쓰기 순서, 손대지 않는 언어, 선검증, 부분 실패. */
class AnimePresentationServiceTest {

  private static final long ANIME_ID = 42L;

  private AnimeRecordWriter writer;
  private AnimeMetaViewRepository metaViews;
  private AnimeMetaService animeMetaService;
  private GuidePageCache guidePageCache;
  private AnimePresentationService service;

  @BeforeEach
  void setUp() {
    writer = Mockito.mock(AnimeRecordWriter.class);
    metaViews = Mockito.mock(AnimeMetaViewRepository.class);
    animeMetaService = Mockito.mock(AnimeMetaService.class);
    guidePageCache = Mockito.mock(GuidePageCache.class);
    service =
        new AnimePresentationService(
            writer,
            metaViews,
            animeMetaService,
            new AssetUrlAssembler("https://asset.yris.live/"),
            guidePageCache);
    given(writer.exists(ANIME_ID)).willReturn(true);
    given(writer.readPresentation(ANIME_ID))
        .willReturn(Optional.of(new StoredPresentation(null, null, null)));
  }

  @Test
  @DisplayName("등록 직후 — 제목·수집값·커버가 다 비고 갈림이 아니다")
  void presentsEmptyAnime() {
    given(metaViews.findByAnimeIdAndEpisodeOrdinalIsNull(ANIME_ID)).willReturn(Optional.empty());

    AnimePresentationResult result = service.presentation(ANIME_ID);

    assertThat(result.titleKo()).isNull();
    assertThat(result.titleEn()).isNull();
    assertThat(result.collectedTitleEn()).isNull();
    assertThat(result.titleEnDiverged()).isFalse();
    assertThat(result.coverAssetUrl()).isNull();
  }

  @Test
  @DisplayName("운영 DB 영어와 수집 영어가 둘 다 있고 다르면 갈림 — 커버는 에셋 주소로 조립한다")
  void flagsDivergedEnglish() {
    given(writer.readPresentation(ANIME_ID))
        .willReturn(
            Optional.of(
                new StoredPresentation("진격의 거인", "Attack on Titan", "cover/42/cover-abc.webp")));
    AnimeMetaView meta = Mockito.mock(AnimeMetaView.class);
    given(meta.getTitleEnglish()).willReturn("Shingeki no Kyojin");
    given(metaViews.findByAnimeIdAndEpisodeOrdinalIsNull(ANIME_ID)).willReturn(Optional.of(meta));

    AnimePresentationResult result = service.presentation(ANIME_ID);

    assertThat(result.titleEnDiverged()).isTrue();
    assertThat(result.collectedTitleEn()).isEqualTo("Shingeki no Kyojin");
    assertThat(result.coverAssetUrl()).isEqualTo("https://asset.yris.live/cover/42/cover-abc.webp");
  }

  @Test
  @DisplayName("끝 공백만 다르면 갈림이 아니다")
  void ignoresTrailingWhitespaceDifference() {
    given(writer.readPresentation(ANIME_ID))
        .willReturn(Optional.of(new StoredPresentation(null, "Attack on Titan ", null)));
    AnimeMetaView meta = Mockito.mock(AnimeMetaView.class);
    given(meta.getTitleEnglish()).willReturn("Attack on Titan");
    given(metaViews.findByAnimeIdAndEpisodeOrdinalIsNull(ANIME_ID)).willReturn(Optional.of(meta));

    assertThat(service.presentation(ANIME_ID).titleEnDiverged()).isFalse();
  }

  @Test
  @DisplayName("없는 작품의 표시 정보는 anime-not-found")
  void rejectsUnknownAnimeOnRead() {
    given(writer.readPresentation(7L)).willReturn(Optional.empty());

    assertThatThrownBy(() -> service.presentation(7L))
        .isInstanceOfSatisfying(
            AnimeException.class,
            exception -> assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.ANIME_NOT_FOUND));
  }

  @Test
  @DisplayName("두 언어 — 한국어는 교정 경로, 그다음 영어를 운영 DB에 쓴다")
  void savesKoreanThenEnglish() {
    service.saveTitles(command(" 진격의 거인 ", "Attack on Titan"));

    InOrder order = inOrder(animeMetaService, writer);
    order
        .verify(animeMetaService)
        .correctAnimeTitle(new CorrectAnimeTitleCommand(ANIME_ID, "진격의 거인", "admin"));
    order.verify(writer).writeTitleEn(ANIME_ID, "Attack on Titan");
    then(guidePageCache).should().invalidate(ANIME_ID);
  }

  @Test
  @DisplayName("영어만 — 교정 계약을 부르지 않는다")
  void savesEnglishOnly() {
    service.saveTitles(command(null, "Attack on Titan"));

    then(animeMetaService).should(never()).correctAnimeTitle(any());
    then(writer).should().writeTitleEn(ANIME_ID, "Attack on Titan");
  }

  @Test
  @DisplayName("공백뿐인 언어는 손대지 않는다 — 지우는 경로가 없다")
  void leavesBlankLanguageUntouched() {
    service.saveTitles(command("  ", "X"));

    then(animeMetaService).should(never()).correctAnimeTitle(any());
    then(writer).should().writeTitleEn(ANIME_ID, "X");
  }

  @Test
  @DisplayName("둘 다 비면 missing-required-field이고 쓰지 않는다")
  void rejectsBothBlank() {
    assertThatThrownBy(() -> service.saveTitles(command(" ", null)))
        .isInstanceOfSatisfying(
            AnimeException.class,
            exception ->
                assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.MISSING_REQUIRED_FIELD))
        .hasMessage("titleKo,titleEn");

    then(animeMetaService).should(never()).correctAnimeTitle(any());
    then(writer).should(never()).writeTitleEn(anyLong(), anyString());
    then(guidePageCache).shouldHaveNoInteractions();
  }

  /** 영어가 너무 길어 실패할 요청이 한국어만 써 놓고 끝나면 안 된다 — 두 언어를 쓰기 전에 함께 본다. */
  @Test
  @DisplayName("영어가 500자를 넘으면 invalid-request이고 한국어도 쓰지 않는다")
  void validatesBothBeforeWriting() {
    assertThatThrownBy(() -> service.saveTitles(command("진격의 거인", "a".repeat(501))))
        .isInstanceOfSatisfying(
            AnimeException.class,
            exception -> assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.INVALID_REQUEST))
        .hasMessage("titleEn");

    then(animeMetaService).should(never()).correctAnimeTitle(any());
  }

  /** 교정 계약은 작품 메타 행이 없으면 만들어 쓴다 — 확인 없이 부르면 없는 작품의 메타 행이 파이프라인에 생긴다. */
  @Test
  @DisplayName("없는 작품이면 anime-not-found이고 교정 계약을 부르지 않는다")
  void rejectsUnknownAnimeBeforeContract() {
    given(writer.exists(7L)).willReturn(false);

    assertThatThrownBy(
            () -> service.saveTitles(new SaveAnimeTitlesCommand(7L, "진격의 거인", null, "admin")))
        .isInstanceOf(AnimeException.class);

    then(animeMetaService).should(never()).correctAnimeTitle(any());
  }

  @Test
  @DisplayName("한국어 교정이 거부되면 그 실패를 그대로 올리고 영어를 쓰지 않는다")
  void stopsWhenKoreanFails() {
    willThrow(AnimeMetaException.contractRejected("rejected"))
        .given(animeMetaService)
        .correctAnimeTitle(any());

    assertThatThrownBy(() -> service.saveTitles(command("진격의 거인", "Attack on Titan")))
        .isInstanceOf(AnimeMetaException.class);

    then(writer).should(never()).writeTitleEn(anyLong(), anyString());
    then(guidePageCache).shouldHaveNoInteractions();
  }

  @Test
  @DisplayName("한국어 성공 뒤 영어 쓰기가 실패하면 upstream-unavailable(titleEn) — 한국어는 되돌리지 않는다")
  void reportsEnglishWriteFailure() {
    willThrow(new IllegalStateException("db down"))
        .given(writer)
        .writeTitleEn(anyLong(), anyString());

    assertThatThrownBy(() -> service.saveTitles(command("진격의 거인", "Attack on Titan")))
        .isInstanceOfSatisfying(
            AnimeException.class,
            exception ->
                assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.UPSTREAM_UNAVAILABLE))
        .hasMessage("titleEn");

    then(animeMetaService).should().correctAnimeTitle(any());
    // 한국어는 바뀌었으므로 캐시를 지운다.
    then(guidePageCache).should().invalidate(ANIME_ID);
  }

  private static SaveAnimeTitlesCommand command(String titleKo, String titleEn) {
    return new SaveAnimeTitlesCommand(ANIME_ID, titleKo, titleEn, "admin");
  }
}
