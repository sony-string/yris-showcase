package com.yris.admin.anime.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;

import com.yris.admin.anime.dto.interdomain.result.AnimeHeaderResult;
import com.yris.admin.anime.exception.AnimeException;
import com.yris.admin.common.exception.ErrorCode;
import com.yris.admin.crossdb.guidegen.entity.AnimeMetaView;
import com.yris.admin.crossdb.guidegen.repository.AnimeMetaViewRepository;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

/**
 * 헤더 조회가 <strong>무엇을 묻고 무엇을 그대로 옮기는가</strong>.
 *
 * <p>값이 실제로 실리는지는 계약 뷰 위에서 봐야 하므로 {@code AnimeHeaderQueryIT}가 진다. 이 자리가 지는 것은 그 위의 두 가지다: 조회가
 * <strong>대표 행 조건을 건 메서드</strong>로 가는가, 그리고 뷰가 준 값을 <strong>손대지 않고</strong> 옮기는가.
 */
class AnimeHeaderServiceTest {

  private static final long ANIME_ID = 21L;

  private AnimeMetaViewRepository animeMetaViewRepository;
  private AnimeHeaderService service;

  @BeforeEach
  void setUp() {
    animeMetaViewRepository = Mockito.mock(AnimeMetaViewRepository.class);
    service = new AnimeHeaderService(animeMetaViewRepository);
  }

  /**
   * 조회가 대표 행 조건을 건 메서드로 간다.
   *
   * <p>좁히지 않은 조회는 예외를 내지 않고 <strong>결과만 조용히 틀어진다</strong> — 회차 행에도 같은 작품 식별자가 실려 있어 1차 캐시가 서로 다른 행을
   * 한 식별자 아래로 합치기 때문이다. 그래서 «어느 메서드를 불렀는가»가 이 슬라이스에서는 구현 세부가 아니라 계약이다.
   */
  @Test
  @DisplayName("대표 행 조건을 건 조회로만 간다")
  void narrowsToTheRepresentativeRow() {
    AnimeMetaView view = metaView("원피스", "ワンピース", "ONE PIECE", "One Piece");
    given(animeMetaViewRepository.findByAnimeIdAndEpisodeOrdinalIsNull(ANIME_ID))
        .willReturn(Optional.of(view));

    service.header(ANIME_ID);

    then(animeMetaViewRepository).should().findByAnimeIdAndEpisodeOrdinalIsNull(ANIME_ID);
    then(animeMetaViewRepository).shouldHaveNoMoreInteractions();
  }

  @Test
  @DisplayName("뷰의 식별자와 제목 4축이 그대로 옮겨진다")
  void copiesEveryTitleAxis() {
    AnimeMetaView view = metaView("원피스", "ワンピース", "ONE PIECE", "One Piece");
    given(animeMetaViewRepository.findByAnimeIdAndEpisodeOrdinalIsNull(ANIME_ID))
        .willReturn(Optional.of(view));

    assertThat(service.header(ANIME_ID))
        .isEqualTo(new AnimeHeaderResult(ANIME_ID, "원피스", "ワンピース", "ONE PIECE", "One Piece"));
  }

  /** 폴백 사슬은 어드민 공용 표시명의 것이다 — 헤더가 그것을 쓰면 «한국어 제목이 확보됐다»는 신호가 거짓이 된다. */
  @Test
  @DisplayName("한국어 제목이 비면 다른 축으로 대체하지 않는다")
  void neverSubstitutesTheKoreanTitle() {
    AnimeMetaView view = metaView(null, "ワンピース", "ONE PIECE", "One Piece");
    given(animeMetaViewRepository.findByAnimeIdAndEpisodeOrdinalIsNull(ANIME_ID))
        .willReturn(Optional.of(view));

    AnimeHeaderResult header = service.header(ANIME_ID);

    assertThat(header.titleKo()).isNull();
    assertThat(header.titleRomaji()).isEqualTo("ONE PIECE");
    assertThat(header.titleEnglish()).isEqualTo("One Piece");
  }

  /** 공백만 있는 값이 «미확보»인지는 화면이 정한다 — 서버가 접으면 그 판단이 두 자리로 갈린다. */
  @Test
  @DisplayName("빈 한국어 제목을 null로 접지 않는다")
  void keepsBlankTitlesAsIs() {
    AnimeMetaView view = metaView("   ", null, null, null);
    given(animeMetaViewRepository.findByAnimeIdAndEpisodeOrdinalIsNull(ANIME_ID))
        .willReturn(Optional.of(view));

    assertThat(service.header(ANIME_ID).titleKo()).isEqualTo("   ");
  }

  /** 회차만 수집된 작품 — 대표 행은 서 있고 제목만 전부 비어 있다. «행이 없다»와 다른 상태다. */
  @Test
  @DisplayName("제목이 하나도 없는 대표 행도 200의 재료다")
  void acceptsRepresentativeRowWithoutAnyTitle() {
    AnimeMetaView view = metaView(35L, null, null, null, null);
    given(animeMetaViewRepository.findByAnimeIdAndEpisodeOrdinalIsNull(35L))
        .willReturn(Optional.of(view));

    assertThat(service.header(35L)).isEqualTo(new AnimeHeaderResult(35L, null, null, null, null));
  }

  /** 등록만 되고 잡을 안 돌린 작품도 이 경로를 탄다 — 정상 상태인데 헤더는 실패로 보이는 대가다. */
  @Test
  @DisplayName("대표 행이 없으면 anime-not-found")
  void reportsMissingRepresentativeRow() {
    given(animeMetaViewRepository.findByAnimeIdAndEpisodeOrdinalIsNull(999L))
        .willReturn(Optional.empty());

    assertThatThrownBy(() -> service.header(999L))
        .isInstanceOf(AnimeException.class)
        .extracting(exception -> ((AnimeException) exception).getErrorCode())
        .isEqualTo(ErrorCode.ANIME_NOT_FOUND);
  }

  private static AnimeMetaView metaView(
      String titleKo, String titleNative, String titleRomaji, String titleEnglish) {
    return metaView(ANIME_ID, titleKo, titleNative, titleRomaji, titleEnglish);
  }

  /**
   * 엔티티는 setter가 없고 생성자도 열려 있지 않다 — 읽기 전용 매핑이라 값을 세우는 수단이 조회뿐이라서 목으로 세운다.
   *
   * <p>부르는 쪽이 이것을 <strong>{@code willReturn} 인자 안에서</strong> 만들면 안 된다. 바깥 스터빙이 아직 끝나지 않은 상태에서 안쪽
   * 스터빙이 시작돼 Mockito가 미완성 스터빙으로 잡는다 — 그래서 전부 지역 변수로 먼저 세운다.
   */
  private static AnimeMetaView metaView(
      long animeId, String titleKo, String titleNative, String titleRomaji, String titleEnglish) {
    AnimeMetaView view = Mockito.mock(AnimeMetaView.class);
    given(view.getAnimeId()).willReturn(animeId);
    given(view.getTitleKo()).willReturn(titleKo);
    given(view.getTitleNative()).willReturn(titleNative);
    given(view.getTitleRomaji()).willReturn(titleRomaji);
    given(view.getTitleEnglish()).willReturn(titleEnglish);
    return view;
  }
}
