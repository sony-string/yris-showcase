package com.yris.admin.publish.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;

import com.yris.admin.common.exception.ErrorCode;
import com.yris.admin.common.guidepage.GuidePageCache;
import com.yris.admin.crossdb.core.entity.Anime;
import com.yris.admin.crossdb.core.entity.AnimeListBadge;
import com.yris.admin.crossdb.core.entity.Episode;
import com.yris.admin.crossdb.core.entity.Translation;
import com.yris.admin.crossdb.core.repository.AnimeRepository;
import com.yris.admin.crossdb.core.repository.EpisodeRepository;
import com.yris.admin.crossdb.core.repository.TranslationRepository;
import com.yris.admin.publish.dto.interdomain.command.UpdateAnimeVisibilityCommand;
import com.yris.admin.publish.dto.interdomain.command.UpdateEpisodeVisibilityCommand;
import com.yris.admin.publish.dto.interdomain.command.UpdateListBadgeCommand;
import com.yris.admin.publish.dto.interdomain.result.ListBadgeResult;
import com.yris.admin.publish.dto.interdomain.result.VisibilityResult;
import com.yris.admin.publish.exception.PublishException;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import tools.jackson.databind.node.JsonNodeFactory;

/**
 * 공개 전 제목 확인의 공백 판정 — 번역 행의 not-blank CHECK가 공백 값을 DB에 못 넣게 해 통합 픽스처로는 만들 수 없다(케이스 88).
 *
 * <p>목록 강조 변경의 판정 순서와 칸 격리도 여기서 본다. 실DB 위의 같은 성질은 {@code ListBadgeIT}가 본다.
 */
class VisibilityServiceTest {

  private static final JsonNodeFactory JSON = JsonNodeFactory.instance;

  private AnimeRepository animeRepository;
  private EpisodeRepository episodeRepository;
  private TranslationRepository translationRepository;
  private PublishContractGateway contractGateway;
  private GuidePageCache guidePageCache;
  private VisibilityService service;

  @BeforeEach
  void setUp() {
    animeRepository = Mockito.mock(AnimeRepository.class);
    translationRepository = Mockito.mock(TranslationRepository.class);
    contractGateway = Mockito.mock(PublishContractGateway.class);
    episodeRepository = Mockito.mock(EpisodeRepository.class);
    guidePageCache = Mockito.mock(GuidePageCache.class);
    service =
        new VisibilityService(
            animeRepository,
            episodeRepository,
            translationRepository,
            contractGateway,
            guidePageCache);
  }

  @Test
  @DisplayName("공백뿐인 영어 제목은 빈 것으로 본다")
  void treatsBlankTitleAsMissing() {
    Anime anime = Anime.minimal(7L);
    given(animeRepository.findById(42L)).willReturn(Optional.of(anime));
    given(translationRepository.findById(7L))
        .willReturn(Optional.of(Translation.authored("진격의 거인", "  ")));

    assertThatThrownBy(() -> service.updateAnime(new UpdateAnimeVisibilityCommand(42L, "opened")))
        .isInstanceOfSatisfying(
            PublishException.class,
            failure -> {
              assertThat(failure.getErrorCode()).isEqualTo(ErrorCode.ANIME_TITLE_MISSING);
              assertThat(failure.getProperties()).containsEntry("missingLanguages", List.of("en"));
            });
    assertThat(anime.getPublishStatus().name()).isEqualTo("closed");
    then(guidePageCache).shouldHaveNoInteractions();
  }

  @Test
  @DisplayName("두 언어가 있으면 연다 — 일본어는 보지 않는다")
  void opensWhenBothTitlesExist() {
    Anime anime = Anime.minimal(7L);
    given(animeRepository.findById(42L)).willReturn(Optional.of(anime));
    given(translationRepository.findById(7L))
        .willReturn(Optional.of(Translation.authored("진격의 거인", "Attack on Titan")));

    service.updateAnime(new UpdateAnimeVisibilityCommand(42L, "opened"));

    assertThat(anime.getPublishStatus().name()).isEqualTo("opened");
  }

  @Test
  @DisplayName("작품 공개를 바꾸면 그 작품의 가이드 페이지 캐시를 지운다")
  void invalidatesGuidePagesOnAnimeVisibilityChange() {
    given(animeRepository.findById(42L)).willReturn(Optional.of(Anime.minimal(7L)));

    service.updateAnime(new UpdateAnimeVisibilityCommand(42L, "closed"));

    then(guidePageCache).should().invalidate(42L);
  }

  @Test
  @DisplayName("회차 공개를 바꾸면 그 회차가 속한 작품의 가이드 페이지 캐시를 지운다")
  void invalidatesGuidePagesOnEpisodeVisibilityChange() {
    given(episodeRepository.findByIdAndAnimeId(5L, 42L))
        .willReturn(Optional.of(Episode.of(1L, 42L, 3, 3, 9L)));

    service.updateEpisode(new UpdateEpisodeVisibilityCommand(42L, 5L, "closed"));

    then(guidePageCache).should().invalidate(42L);
  }

  @Nested
  @DisplayName("목록 강조")
  class ListBadge {

    @Test
    @DisplayName("닫힌 작품에도 켜지고 공개 상태는 그대로다")
    void turnsOnForClosedAnimeWithoutTouchingVisibility() {
      Anime anime = Anime.minimal(7L);
      given(animeRepository.findById(42L)).willReturn(Optional.of(anime));

      ListBadgeResult result =
          service.updateListBadge(new UpdateListBadgeCommand(42L, JSON.stringNode("new")));

      assertThat(result.listBadge()).isEqualTo("new");
      assertThat(anime.getListBadge()).isEqualTo(AnimeListBadge.NEW);
      assertThat(anime.getPublishStatus().name()).isEqualTo("closed");
      then(translationRepository).shouldHaveNoInteractions();
      // 목록 강조는 가이드 페이지에 실리지 않는다.
      then(guidePageCache).shouldHaveNoInteractions();
    }

    @Test
    @DisplayName("바꾸고 끈다 — 끄면 결과도 null이다")
    void switchesThenTurnsOff() {
      Anime anime = Anime.minimal(7L);
      given(animeRepository.findById(42L)).willReturn(Optional.of(anime));

      service.updateListBadge(new UpdateListBadgeCommand(42L, JSON.stringNode("new")));
      service.updateListBadge(new UpdateListBadgeCommand(42L, JSON.stringNode("update")));
      assertThat(anime.getListBadge()).isEqualTo(AnimeListBadge.UPDATE);

      ListBadgeResult off =
          service.updateListBadge(new UpdateListBadgeCommand(42L, JSON.nullNode()));

      assertThat(off.listBadge()).isNull();
      assertThat(anime.getListBadge()).isNull();
    }

    @Test
    @DisplayName("키가 없으면 작품을 찾기 전에 400이다")
    void missingKeyIsRejectedBeforeLookup() {
      assertThatThrownBy(() -> service.updateListBadge(new UpdateListBadgeCommand(42L, null)))
          .isInstanceOfSatisfying(
              PublishException.class,
              failure -> assertThat(failure.getErrorCode()).isEqualTo(ErrorCode.INVALID_REQUEST));
      then(animeRepository).shouldHaveNoInteractions();
    }

    @Test
    @DisplayName("작품이 없으면 404 anime-not-found다")
    void unknownAnimeIsNotFound() {
      given(animeRepository.findById(42L)).willReturn(Optional.empty());

      assertThatThrownBy(
              () ->
                  service.updateListBadge(
                      new UpdateListBadgeCommand(42L, JSON.stringNode("update"))))
          .isInstanceOfSatisfying(
              PublishException.class,
              failure -> assertThat(failure.getErrorCode()).isEqualTo(ErrorCode.ANIME_NOT_FOUND));
    }

    @Test
    @DisplayName("공개 축 조회에 강조 계약값이 실리고, 없으면 null이다")
    void readCarriesTheBadgeCode() {
      Anime anime = Anime.minimal(7L);
      given(animeRepository.findById(42L)).willReturn(Optional.of(anime));
      given(contractGateway.countPublishedViews(42L)).willReturn(3L);

      assertThat(service.read(42L).listBadge()).isNull();

      anime.changeListBadge(AnimeListBadge.UPDATE);
      VisibilityResult result = service.read(42L);

      assertThat(result.listBadge()).isEqualTo("update");
      assertThat(result.status()).isEqualTo("closed");
      assertThat(result.publishedViewCount()).isEqualTo(3);
    }
  }
}
