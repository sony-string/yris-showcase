package com.yris.admin.animemeta.service;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;

import com.yris.admin.animemeta.dto.interdomain.command.UpdateSeasonDisplayStartCommand;
import com.yris.admin.animemeta.exception.AnimeMetaException;
import com.yris.admin.common.guidepage.GuidePageCache;
import com.yris.admin.crossdb.core.entity.Season;
import com.yris.admin.crossdb.core.repository.AnimeRepository;
import com.yris.admin.crossdb.core.repository.SeasonRepository;
import com.yris.admin.crossdb.core.repository.SeasonRepository.SeasonDisplayRow;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import tools.jackson.databind.node.JsonNodeFactory;

/**
 * 시작 번호 저장이 가이드 페이지 캐시를 언제 지우는가(SPEC-FDH-371-api 케이스 22).
 *
 * <p>가이드 첫 HTML이 회차 이름을 표시 번호로 적으므로 저장에 성공하면 그 작품 캐시를 지우고, 거절된 요청은 지우지 않는다. 저장 자체와 응답 모양은 {@code
 * SeasonDisplayIT}가 실DB 위에서 본다.
 */
class SeasonDisplayServiceTest {

  private static final JsonNodeFactory JSON = JsonNodeFactory.instance;

  private AnimeRepository animeRepository;
  private SeasonRepository seasonRepository;
  private GuidePageCache guidePageCache;
  private SeasonDisplayService service;

  @BeforeEach
  void setUp() {
    animeRepository = Mockito.mock(AnimeRepository.class);
    seasonRepository = Mockito.mock(SeasonRepository.class);
    guidePageCache = Mockito.mock(GuidePageCache.class);
    service = new SeasonDisplayService(animeRepository, seasonRepository, guidePageCache);
  }

  @Test
  @DisplayName("저장에 성공하면 그 작품의 가이드 페이지 캐시를 지운다")
  void invalidatesGuidePageOnSuccess() {
    given(animeRepository.existsById(42L)).willReturn(true);
    given(seasonRepository.findByAnimeIdAndSeasonNumber(42L, 2))
        .willReturn(Optional.of(Season.of(42L, 2)));
    SeasonDisplayRow row = Mockito.mock(SeasonDisplayRow.class);
    given(row.getSeasonNumber()).willReturn(2);
    given(seasonRepository.findDisplayRows(42L, 2)).willReturn(List.of(row));

    service.updateDisplayStart(new UpdateSeasonDisplayStartCommand(42L, 2, JSON.numberNode(0)));

    then(guidePageCache).should().invalidate(42L);
  }

  @Test
  @DisplayName("형식 위반·없는 시즌은 캐시를 지우지 않는다")
  void rejectedRequestsDoNotInvalidate() {
    given(animeRepository.existsById(42L)).willReturn(true);
    given(seasonRepository.findByAnimeIdAndSeasonNumber(42L, 9)).willReturn(Optional.empty());

    assertThatThrownBy(
            () ->
                service.updateDisplayStart(
                    new UpdateSeasonDisplayStartCommand(42L, 2, JSON.numberNode(-1))))
        .isInstanceOf(AnimeMetaException.class);
    assertThatThrownBy(
            () ->
                service.updateDisplayStart(
                    new UpdateSeasonDisplayStartCommand(42L, 2, JSON.numberNode(10000))))
        .isInstanceOf(AnimeMetaException.class);
    assertThatThrownBy(
            () ->
                service.updateDisplayStart(
                    new UpdateSeasonDisplayStartCommand(42L, 9, JSON.numberNode(0))))
        .isInstanceOf(AnimeMetaException.class);

    then(guidePageCache).shouldHaveNoInteractions();
  }
}
