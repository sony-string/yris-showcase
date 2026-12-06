package com.yris.core.inquiry.repository;

import static org.assertj.core.api.Assertions.assertThat;

import com.yris.core.inquiry.repository.InquiryCategoryQueryRepository.CategoryRow;
import com.yris.core.testsupport.PostgresDataJpaTest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

/**
 * 카테고리 목록 읽기 — 정렬·숨김 제외와 언어 해소.
 *
 * <p>번역 폴백을 슬라이스에서 보는 이유: 저작이 두 언어를 동시에 채우지 않아도 되는 설계라(ko 먼저, en 나중) 미저작 상태가 정상 경로이고, 그때 화면이 빈 문자열을
 * 받으면 안 된다.
 */
@PostgresDataJpaTest
class InquiryCategoryQueryRepositoryTest {

  @Autowired private JdbcTemplate jdbcTemplate;

  private InquiryCategoryQueryRepository repository;

  @BeforeEach
  void setUp() {
    repository = new InquiryCategoryQueryRepository(new NamedParameterJdbcTemplate(jdbcTemplate));
  }

  @Test
  @DisplayName("숨기지 않은 카테고리를 표시 순서대로 준다")
  void listsVisibleCategoriesInDisplayOrder() {
    jdbcTemplate.update("update inquiry_category set hidden = true where slug = 'bug-report'");

    assertThat(repository.findVisible("ko", false))
        .extracting(CategoryRow::slug)
        .containsExactly(
            "anime-request", "guide-error-report", "feature-request", "partnership", "other");
  }

  @Test
  @DisplayName("요청 언어로 라벨과 안내를 해소한다")
  void resolvesRequestedLanguage() {
    assertThat(repository.findVisible("en", false))
        .filteredOn(row -> "partnership".equals(row.slug()))
        .singleElement()
        .extracting(CategoryRow::label, CategoryRow::description)
        .containsExactly("Partnership", "Collaboration and partnership proposals");
  }

  @Test
  @DisplayName("요청 언어 값이 미저작이면 한국어로 대신한다")
  void fallsBackToKoreanWhenTranslationIsMissing() {
    jdbcTemplate.update(
        """
        update translation set en_text = null
         where id = (select label_translation_id from inquiry_category where slug = 'other')
        """);

    assertThat(repository.findVisible("en", false))
        .filteredOn(row -> "other".equals(row.slug()))
        .singleElement()
        .extracting(CategoryRow::label)
        .isEqualTo("기타");
  }

  @Test
  @DisplayName("안내가 아예 없으면 빈 값으로 둔다")
  void leavesDescriptionNullWhenUnwritten() {
    jdbcTemplate.update(
        "update inquiry_category set description_translation_id = null where slug = 'other'");

    assertThat(repository.findVisible("ko", false))
        .filteredOn(row -> "other".equals(row.slug()))
        .singleElement()
        .extracting(CategoryRow::description)
        .isNull();
  }

  // 오늘 시드에는 회원 전용 창구가 없다 — 두 경로가 같은 여섯을 본다.
  @Test
  @DisplayName("시드 상태에서는 두 경로가 같은 여섯 창구를 표시 순서대로 받는다")
  void carriesEveryVisibleCategoryInOrderOnBothPaths() {
    String[] seeded = {
      "anime-request", "guide-error-report", "bug-report", "feature-request", "partnership", "other"
    };

    assertThat(repository.findVisible("ko", false))
        .extracting(CategoryRow::slug)
        .containsExactly(seeded);
    assertThat(repository.findVisible("ko", true))
        .extracting(CategoryRow::slug)
        .containsExactly(seeded);
  }

  @Test
  @DisplayName("회원 전용 창구는 비회원 목록에서만 빠진다")
  void hidesMemberOnlyCategoryFromVisitorPath() {
    jdbcTemplate.update(
        "update inquiry_category set visitor_email_required = null where slug = 'partnership'");

    assertThat(repository.findVisible("ko", false))
        .extracting(CategoryRow::slug)
        .contains("partnership");
    assertThat(repository.findVisible("ko", true))
        .extracting(CategoryRow::slug)
        .doesNotContain("partnership");
  }

  @Test
  @DisplayName("라벨 조회는 숨긴 카테고리도 찾는다")
  void findsLabelEvenForHiddenCategory() {
    jdbcTemplate.update("update inquiry_category set hidden = true where slug = 'bug-report'");

    assertThat(repository.findLabel("bug-report", "ko")).contains("버그 리포트");
  }
}
