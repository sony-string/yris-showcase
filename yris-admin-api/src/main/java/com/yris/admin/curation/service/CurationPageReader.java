package com.yris.admin.curation.service;

import com.yris.admin.crossdb.core.repository.CurationItemRepository;
import com.yris.admin.crossdb.core.repository.CurationItemRepository.ItemRow;
import com.yris.admin.crossdb.core.repository.CurationSectionRepository;
import com.yris.admin.crossdb.core.repository.CurationSectionRepository.SectionRow;
import com.yris.admin.curation.dto.interdomain.result.CurationPageResult;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 페이지 모수의 읽기 경계 — 섹션·항목 두 쿼리를 한 readOnly 트랜잭션(같은 스냅샷)에서 읽어 조립한다.
 *
 * <p>정렬·게시 여부·표시명 폴백은 SQL이 끝냈고, 행 → 결과 조립(커버 URL 포함)은 {@link CurationPageAssembler}가 진다 — 생성 응답의
 * 조립과 같은 지점이다.
 */
@Service
@RequiredArgsConstructor
@Transactional(transactionManager = "coreTransactionManager", readOnly = true)
public class CurationPageReader {

  private static final String LIKE_ESCAPE = "\\";

  private final CurationSectionRepository curationSectionRepository;
  private final CurationItemRepository curationItemRepository;
  private final CurationPageAssembler curationPageAssembler;

  /**
   * 페이지 모수 전량.
   *
   * @param status 정규화된 게시 여부 거르기 — null이면 전량
   * @param searchText 정규화된 검색어(소문자) — null이면 거르지 않음
   */
  public CurationPageResult page(String status, String searchText) {
    List<SectionRow> sectionRows =
        curationSectionRepository.findPageRows(status, likePattern(searchText));
    if (sectionRows.isEmpty()) {
      return new CurationPageResult(List.of());
    }
    Map<Long, List<CurationPageResult.Item>> itemsBySection =
        curationItemRepository
            .findRowsBySectionIds(sectionRows.stream().map(SectionRow::getSectionId).toList())
            .stream()
            .collect(
                Collectors.groupingBy(
                    ItemRow::getSectionId,
                    Collectors.mapping(curationPageAssembler::toItem, Collectors.toList())));
    return new CurationPageResult(
        sectionRows.stream()
            .map(
                row ->
                    curationPageAssembler.toSection(
                        row, itemsBySection.getOrDefault(row.getSectionId(), List.of())))
            .toList());
  }

  /**
   * LIKE 패턴 조립 — 검색어 안의 와일드카드를 이스케이프해 글자 그대로 매칭한다. 이스케이프가 빠지면 {@code %}·{@code _}가 든 검색어가 전량 매칭으로
   * 새는 계열의 결함이 된다.
   */
  private static String likePattern(String searchText) {
    if (searchText == null) {
      return null;
    }
    String escaped =
        searchText
            .replace(LIKE_ESCAPE, LIKE_ESCAPE + LIKE_ESCAPE)
            .replace("%", LIKE_ESCAPE + "%")
            .replace("_", LIKE_ESCAPE + "_");
    return "%" + escaped.toLowerCase(Locale.ROOT) + "%";
  }
}
