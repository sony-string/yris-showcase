package com.yris.admin.curation.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;

import com.yris.admin.common.asset.AssetUrlAssembler;
import com.yris.admin.crossdb.core.repository.CurationItemRepository.ItemRow;
import com.yris.admin.crossdb.core.repository.CurationSectionRepository.SectionRow;
import com.yris.admin.curation.dto.interdomain.result.CurationPageResult;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/**
 * 조회 행 → 결과 조립 — 목록 읽기와 생성 응답이 <strong>같은 조립</strong>을 쓰므로 이 한 지점이 두 화면의 모양을 함께 정한다.
 *
 * <p>커버 주소는 «만들 수 없으면 만들지 않는다»가 규율이다. 저장하는 값은 키뿐이고 도메인은 배포 설정이 쥐고 있어, 둘 중 하나가 없는데 억지로 이어 붙이면 화면에
 * 링크는 서는데 눌러도 닿지 않는다(트레이스 주소 조립과 같은 판단).
 */
class CurationPageAssemblerTest {

  private static final String BASE = "https://cdn.test";
  private static final String COVER_KEY = "covers/one-piece.jpg";
  private static final long SECTION_ID = 12L;
  private static final long ONE_PIECE_ID = 21L;

  @Nested
  @DisplayName("커버 주소")
  class CoverUrl {

    @Test
    @DisplayName("키와 base가 다 있으면 완성 주소가 나온다")
    void assemblesCompleteUrl() {
      assertThat(coverUrlOf(BASE, COVER_KEY)).isEqualTo("https://cdn.test/covers/one-piece.jpg");
    }

    @Test
    @DisplayName("커버 키가 없으면 주소도 없다")
    void omitsUrlWithoutStoredKey() {
      assertThat(coverUrlOf(BASE, null)).isNull();
    }

    /** 배포 설정이 비어 있는 것은 «주소를 아직 정하지 않았다»다 — 코드가 기본값을 지어내면 엉뚱한 곳으로 보내는 링크가 된다. */
    @Test
    @DisplayName("배포에 에셋 주소가 없으면 주소도 없다")
    void omitsUrlWithoutConfiguredBase() {
      assertThat(coverUrlOf(null, COVER_KEY)).isNull();
      assertThat(coverUrlOf("", COVER_KEY)).isNull();
      assertThat(coverUrlOf("   ", COVER_KEY)).isNull();
    }

    /** 설정 표기 차이가 이중 슬래시로 새지 않는다 — CDN이 {@code //}를 다른 경로로 보는 순간 404가 된다. */
    @Test
    @DisplayName("base 끝의 슬래시는 몇 개든 걷어 낸다")
    void stripsEveryTrailingSlash() {
      assertThat(coverUrlOf(BASE + "/", COVER_KEY))
          .isEqualTo("https://cdn.test/covers/one-piece.jpg");
      assertThat(coverUrlOf(BASE + "///", COVER_KEY))
          .isEqualTo("https://cdn.test/covers/one-piece.jpg");
      assertThat(coverUrlOf("  " + BASE + "/  ", COVER_KEY))
          .as("설정 값에 딸려 온 공백도 주소의 일부가 되지 않는다")
          .isEqualTo("https://cdn.test/covers/one-piece.jpg");
    }

    private static String coverUrlOf(String assetBaseUrl, String coverAssetKey) {
      return new CurationPageAssembler(new AssetUrlAssembler(assetBaseUrl))
          .toItem(itemRow(coverAssetKey))
          .coverUrl();
    }
  }

  @Nested
  @DisplayName("행 → 결과")
  class RowMapping {

    @Test
    @DisplayName("섹션 행의 저작 값과 게시 순서가 그대로 실린다")
    void carriesEverySectionField() {
      Instant updatedAt = Instant.parse("2026-08-14T03:00:00Z");
      SectionRow row = mock(SectionRow.class);
      given(row.getSectionId()).willReturn(SECTION_ID);
      given(row.getSlug()).willReturn("beginner-friendly");
      given(row.getTitleKo()).willReturn("입문용");
      given(row.getTitleEn()).willReturn("Beginner friendly");
      given(row.getSubtitleKo()).willReturn("처음 보는 사람에게");
      given(row.getPublishedOrder()).willReturn(2);
      given(row.getUpdatedAt()).willReturn(updatedAt);
      CurationPageResult.Item item =
          new CurationPageAssembler(new AssetUrlAssembler(BASE)).toItem(itemRow(COVER_KEY));

      CurationPageResult.Section section =
          new CurationPageAssembler(new AssetUrlAssembler(BASE)).toSection(row, List.of(item));

      assertThat(section.sectionId()).isEqualTo(SECTION_ID);
      assertThat(section.slug()).isEqualTo("beginner-friendly");
      assertThat(section.titleKo()).isEqualTo("입문용");
      assertThat(section.titleEn()).isEqualTo("Beginner friendly");
      assertThat(section.subtitleKo()).isEqualTo("처음 보는 사람에게");
      assertThat(section.subtitleEn()).as("미저작 영문 부제는 null로 남는다").isNull();
      assertThat(section.publishedOrder()).isEqualTo(2);
      assertThat(section.updatedAt()).isEqualTo(updatedAt);
      assertThat(section.items()).containsExactly(item);
    }

    @Test
    @DisplayName("항목 행의 미리보기 재료가 그대로 실린다")
    void carriesEveryItemField() {
      CurationPageResult.Item item =
          new CurationPageAssembler(new AssetUrlAssembler(BASE)).toItem(itemRow(COVER_KEY));

      assertThat(item.animeId()).isEqualTo(ONE_PIECE_ID);
      assertThat(item.displayTitle()).isEqualTo("원피스");
      assertThat(item.genreCode()).isEqualTo("adventure");
      assertThat(item.totalEpisodes()).isEqualTo(1100);
      assertThat(item.opened()).isTrue();
      assertThat(item.displayOrder()).isEqualTo(1);
      assertThat(item.reasonKo()).isEqualTo("길지만 쉽다");
      assertThat(item.reasonEn()).as("미저작 영문 이유는 null로 남는다").isNull();
    }
  }

  private static ItemRow itemRow(String coverAssetKey) {
    ItemRow row = mock(ItemRow.class);
    given(row.getAnimeId()).willReturn(ONE_PIECE_ID);
    given(row.getDisplayTitle()).willReturn("원피스");
    given(row.getCoverAssetKey()).willReturn(coverAssetKey);
    given(row.getGenreCode()).willReturn("adventure");
    given(row.getTotalEpisodes()).willReturn(1100);
    given(row.getOpened()).willReturn(true);
    given(row.getDisplayOrder()).willReturn(1);
    given(row.getReasonKo()).willReturn("길지만 쉽다");
    return row;
  }
}
