package com.yris.admin.curation.service;

import com.yris.admin.common.asset.AssetUrlAssembler;
import com.yris.admin.crossdb.core.repository.CurationItemRepository.ItemRow;
import com.yris.admin.crossdb.core.repository.CurationSectionRepository.SectionRow;
import com.yris.admin.curation.dto.interdomain.result.CurationPageResult;
import java.util.List;
import org.springframework.stereotype.Service;

/**
 * 조회 행 → 결과 조립의 단일 지점 — 페이지 모수 읽기와 생성 응답(쓰기 트랜잭션 안 재조회)이 같은 조립을 쓴다.
 *
 * <p>커버 완성 URL 조립은 {@link AssetUrlAssembler}가 든다 — 저장하는 값은 키이고 도메인은 배포 설정값이다. base가 비어 있으면 URL이 없다:
 * 반쪽 주소를 내면 링크는 서는데 눌러도 닿지 않는다(트레이스 주소 조립과 같은 판단).
 */
@Service
class CurationPageAssembler {

  private final AssetUrlAssembler assetUrlAssembler;

  CurationPageAssembler(AssetUrlAssembler assetUrlAssembler) {
    this.assetUrlAssembler = assetUrlAssembler;
  }

  CurationPageResult.Section toSection(SectionRow row, List<CurationPageResult.Item> items) {
    return new CurationPageResult.Section(
        row.getSectionId(),
        row.getSlug(),
        row.getTitleKo(),
        row.getTitleEn(),
        row.getSubtitleKo(),
        row.getSubtitleEn(),
        row.getPublishedOrder(),
        row.getUpdatedAt(),
        items);
  }

  CurationPageResult.Item toItem(ItemRow row) {
    return new CurationPageResult.Item(
        row.getAnimeId(),
        row.getDisplayTitle(),
        assetUrlAssembler.absoluteOrNull(row.getCoverAssetKey()),
        row.getGenreCode(),
        row.getTotalEpisodes(),
        row.getOpened(),
        row.getDisplayOrder(),
        row.getReasonKo(),
        row.getReasonEn());
  }
}
