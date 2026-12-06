package com.yris.admin.anime.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.Mockito.never;

import com.yris.admin.anime.dto.interdomain.query.ExternalAnimeTitleQuery;
import com.yris.admin.anime.dto.interdomain.result.ExternalAnimeCandidatesResult.ProviderStatus;
import com.yris.admin.anime.dto.interdomain.result.ExternalAnimeTitlesResult;
import com.yris.admin.anime.exception.AnimeException;
import com.yris.admin.common.exception.ErrorCode;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

/** 제목 불러오기 — 공급자별 독립 블록, 파라미터 검증, 안 보낸 쪽은 부르지 않음. */
class ExternalAnimeTitleServiceTest {

  private AnilistCandidateProvider anilist;
  private TmdbCandidateProvider tmdb;
  private ExecutorService executor;
  private ExternalAnimeTitleService service;

  @BeforeEach
  void setUp() {
    anilist = Mockito.mock(AnilistCandidateProvider.class);
    tmdb = Mockito.mock(TmdbCandidateProvider.class);
    executor = Executors.newVirtualThreadPerTaskExecutor();
    service = new ExternalAnimeTitleService(anilist, tmdb, executor);
  }

  @AfterEach
  void shutdownExecutor() {
    executor.close();
  }

  @Test
  @DisplayName("두 식별자를 보내면 영어·한국어 블록이 다 ok")
  void fetchesBothTitles() {
    given(anilist.fetchEnglishTitle(16498)).willReturn("Attack on Titan");
    given(tmdb.fetchKoreanTitle(1429L)).willReturn("진격의 거인");

    ExternalAnimeTitlesResult result = fetch("16498", "1429");

    assertThat(result.anilist().status()).isEqualTo(ProviderStatus.ok);
    assertThat(result.anilist().title()).isEqualTo("Attack on Titan");
    assertThat(result.tmdb().status()).isEqualTo(ProviderStatus.ok);
    assertThat(result.tmdb().title()).isEqualTo("진격의 거인");
  }

  /** «값 없음»은 실패가 아니다 — 화면은 빈 칸으로 두고 사람이 넣는다. */
  @Test
  @DisplayName("공급자가 값을 주지 않으면 ok + null")
  void keepsOkWithNullTitle() {
    given(anilist.fetchEnglishTitle(1)).willReturn(null);

    ExternalAnimeTitlesResult result = fetch("1", null);

    assertThat(result.anilist().status()).isEqualTo(ProviderStatus.ok);
    assertThat(result.anilist().title()).isNull();
  }

  @Test
  @DisplayName("한쪽이 실패하면 그 블록만 failed이고 다른 쪽 값은 그대로다")
  void isolatesProviderFailure() {
    given(anilist.fetchEnglishTitle(16498)).willThrow(new IllegalStateException("timeout"));
    given(tmdb.fetchKoreanTitle(1429L)).willReturn("진격의 거인");

    ExternalAnimeTitlesResult result = fetch("16498", "1429");

    assertThat(result.anilist().status()).isEqualTo(ProviderStatus.failed);
    assertThat(result.anilist().title()).isNull();
    assertThat(result.tmdb().title()).isEqualTo("진격의 거인");
  }

  @Test
  @DisplayName("한쪽만 보내면 다른 블록은 null이고 그 공급자는 부르지 않는다")
  void skipsProviderWithoutId() {
    given(tmdb.fetchKoreanTitle(1429L)).willReturn("진격의 거인");

    ExternalAnimeTitlesResult result = fetch(null, "1429");

    assertThat(result.anilist()).isNull();
    then(anilist).should(never()).fetchEnglishTitle(anyInt());
  }

  @Test
  @DisplayName("둘 다 없으면 missing-required-field이고 공급자를 부르지 않는다")
  void rejectsMissingIds() {
    assertThatThrownBy(() -> fetch(null, " "))
        .isInstanceOfSatisfying(
            AnimeException.class,
            exception ->
                assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.MISSING_REQUIRED_FIELD))
        .hasMessage("anilistMediaId,tmdbSeriesId");

    then(anilist).should(never()).fetchEnglishTitle(anyInt());
    then(tmdb).should(never()).fetchKoreanTitle(anyLong());
  }

  @Test
  @DisplayName("양의 정수가 아니면 invalid-request이고 공급자를 부르지 않는다")
  void rejectsMalformedIds() {
    assertThatThrownBy(() -> fetch("0", "1429"))
        .isInstanceOfSatisfying(
            AnimeException.class,
            exception -> assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.INVALID_REQUEST))
        .hasMessage("anilistMediaId");
    assertThatThrownBy(() -> fetch("16498", "abc"))
        .isInstanceOfSatisfying(
            AnimeException.class,
            exception -> assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.INVALID_REQUEST))
        .hasMessage("tmdbSeriesId");
    assertThatThrownBy(() -> fetch("4294967296", null))
        .as("AniList 식별자는 GraphQL Int 범위다")
        .isInstanceOf(AnimeException.class);

    then(anilist).should(never()).fetchEnglishTitle(anyInt());
    then(tmdb).should(never()).fetchKoreanTitle(anyLong());
  }

  private ExternalAnimeTitlesResult fetch(String anilistMediaId, String tmdbSeriesId) {
    return service.fetch(new ExternalAnimeTitleQuery(anilistMediaId, tmdbSeriesId));
  }
}
