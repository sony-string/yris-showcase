package com.yris.admin.crossdb.core.repository;

import com.yris.admin.crossdb.core.entity.InquiryCategory;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

/**
 * {@code yris_core.inquiry_category} 읽기 — 목록 필터의 선택지 원천.
 *
 * <p>숨긴 카테고리도 낸다. 어드민 목록이 그 카테고리의 기존 문의를 계속 다루므로 필터에서 고를 수 있어야 하고, 숨김 여부는 값으로 함께 내려 화면이 표시한다.
 *
 * <p>core-api 를 호출하지 않고 직접 읽는다 — 어드민은 이 논리 DB 에 접근 권한이 있고, 서비스 간 사본을 두지 않는 것이 데이터 경계 규범이다.
 */
public interface InquiryCategoryRepository extends JpaRepository<InquiryCategory, Long> {

  /** 전체 카테고리 — 표시 순서대로, 동률은 식별자순. 라벨은 한국어이고 미저작이면 호출부가 slug 로 대신한다. */
  @Query(
      """
      select c.slug as slug,
             label.koText as labelKo,
             c.hidden as hidden,
             c.displayOrder as displayOrder
        from InquiryCategory c
        left join Translation label on label.id = c.labelTranslationId
       order by c.displayOrder, c.id
      """)
  List<CategoryRow> findAllRows();

  /** 카테고리 한 줄 — 라벨은 미저작이면 {@code null}이다. */
  interface CategoryRow {
    String getSlug();

    String getLabelKo();

    boolean getHidden();

    Integer getDisplayOrder();
  }
}
