package com.yris.cowatch.catalog.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.yris.cowatch.catalog.dto.interdomain.query.CowatchTitleSearchQuery;
import com.yris.cowatch.catalog.dto.interdomain.result.CowatchTitlePageResult;
import com.yris.cowatch.catalog.repository.CatalogQueryRepository;
import com.yris.cowatch.catalog.repository.CatalogQueryRepository.TitleListRow;
import com.yris.cowatch.common.asset.AssetProperties;
import com.yris.cowatch.common.asset.AssetUrlFactory;
import com.yris.cowatch.common.catalog.AnimeTitle;
import com.yris.cowatch.common.catalog.CatalogClient;
import com.yris.cowatch.common.catalog.SupportedTitle;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 표시 이름의 {@code #n}은 {@code yris-docs/story/fdh-230-같이보기-작품-회차-수집/fdh-264-작품-조회-서버/spec.md} 케이스 표
 * 번호다.
 */
class CowatchTitleQueryServiceTest {

  private final CatalogClient catalogClient = mock(CatalogClient.class);
  private final CatalogQueryRepository repository = mock(CatalogQueryRepository.class);
  private final CowatchTitleQueryService service =
      new CowatchTitleQueryService(
          catalogClient,
          repository,
          new AssetUrlFactory(new AssetProperties("https://asset.test")));

  @Test
  @DisplayName("#31 — 작품 조회가 empty면 없는 작품 예외를 던진다")
  void detailNotFound() {
    when(catalogClient.findSupportedTitle(9)).thenReturn(Optional.empty());

    assertThatThrownBy(() -> service.detail(9))
        .isInstanceOf(CowatchTitleNotFoundException.class)
        .extracting(e -> ((CowatchTitleNotFoundException) e).errorCode())
        .isEqualTo(CatalogErrorCode.COWATCH_TITLE_NOT_FOUND);
  }

  @Test
  @DisplayName("상세는 작품 조회 결과를 그대로 준다")
  void detailFound() {
    SupportedTitle title =
        new SupportedTitle(9, null, new AnimeTitle("작품", null), null, null, List.of());
    when(catalogClient.findSupportedTitle(9)).thenReturn(Optional.of(title));

    assertThat(service.detail(9)).isSameAs(title);
  }

  @Test
  @DisplayName("#49 — 쪽 번호로 건너뛸 수를 셈하고 한 쪽 크기는 20이다")
  void searchPage() {
    when(repository.searchPublished("귀환자", 160)).thenReturn(List.of());
    when(repository.countPublished("귀환자")).thenReturn(21L);

    CowatchTitlePageResult result = service.search(new CowatchTitleSearchQuery("귀환자", 9));

    assertThat(result).isEqualTo(new CowatchTitlePageResult(List.of(), 9, 20, 21));
  }

  @Test
  @DisplayName("#28 — 목록 작품명도 공백뿐인 언어를 null로 내고, 커버 키는 CDN 절대 주소로 낸다")
  void searchMapsTitles() {
    when(repository.searchPublished(null, 0))
        .thenReturn(
            List.of(
                new TitleListRow(1, 3L, "장송의 프리렌", "", "cowatch/titles/1/cover.jpg"),
                new TitleListRow(2, null, null, "Only", null)));
    when(repository.countPublished(null)).thenReturn(2L);

    assertThat(service.search(new CowatchTitleSearchQuery(null, 1)).items())
        .containsExactly(
            new CowatchTitlePageResult.Item(
                1,
                3L,
                new AnimeTitle("장송의 프리렌", null),
                "https://asset.test/cowatch/titles/1/cover.jpg"),
            new CowatchTitlePageResult.Item(2, null, new AnimeTitle(null, "Only"), null));
  }
}
