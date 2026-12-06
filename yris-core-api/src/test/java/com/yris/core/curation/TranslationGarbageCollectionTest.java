package com.yris.core.curation;

import static org.assertj.core.api.Assertions.assertThat;

import com.yris.core.curation.CurationFixtures.AnimeRow;
import com.yris.core.curation.CurationFixtures.ItemRow;
import com.yris.core.curation.CurationFixtures.SectionRow;
import com.yris.core.testsupport.PostgresDataJpaTest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * 고아 번역 행 회수(GC)와 감사 뷰.
 *
 * <p>포인터 방향이 <strong>부모 → 번역</strong>이라 {@code ON DELETE CASCADE}가 번역 행을 회수하지 못한다(방향이 반대다). 회수를 DB
 * 트리거가 지는 이유는 소유와 실행이 어긋나기 때문이다: 큐레이션의 쓰기 주체가 admin-api라 "부모 행을 DELETE 하는 코드는 스키마를 가진 앱에 없다. GC를
 * core-api의 JPA/서비스 계층에 두면 실제 삭제 경로에서 한 번도 실행되지 않는다."
 *
 * <p>회수되어야 하는 계기는 <strong>세 가지</strong>다: 부모 행 DELETE · 포인터 교체 UPDATE · 포인터 NULL화 UPDATE. 하나라도 빠지면
 * 무증상 누수가 되고, 누수가 쌓이면 탐지 능력 자체가 사라진다 — "이 불변식의 주 목적은 자원 회수가 아니라 탐지 능력 보존이다. 방치된 옛 고아가 n개 있으면 새로 생긴
 * 누수(n→n+1)가 묻힌다." 아래 테스트는 세 계기를 각각 찍고, 뒤쪽 케이스들이 "지우면 안 되는 것"의 반대편을 찍는다.
 */
@PostgresDataJpaTest
class TranslationGarbageCollectionTest {

  @Autowired private JdbcTemplate jdbcTemplate;

  private CurationFixtures fixtures;

  @BeforeEach
  void setUp() {
    fixtures = new CurationFixtures(jdbcTemplate);
  }

  /**
   * 계기 ① 부모 DELETE — 포인터가 <strong>둘</strong>인 부모라 트리거가 컬럼 하나만 처리하고 끝나지 않는지도 함께 본다.
   *
   * <p>제목만 회수하고 부제를 놓치는 것이 이 형태의 전형적 누수다(새 포인터 컬럼을 추가하며 트리거를 하나만 다는 실수).
   */
  @Test
  @DisplayName("섹션을 지우면 제목·부제 번역 행이 함께 회수된다")
  void deletingSectionReclaimsItsTranslations() {
    long titleId = fixtures.insertTranslation("섹션 제목", "Section title");
    long subtitleId = fixtures.insertTranslation("섹션 부제", "Section subtitle");
    long sectionId =
        fixtures.insertSection(SectionRow.of("doomed", titleId).withSubtitle(subtitleId));

    jdbcTemplate.update("DELETE FROM curation_section WHERE id = ?", sectionId);

    assertThat(translationExists(titleId)).isFalse();
    assertThat(translationExists(subtitleId)).isFalse();
    assertThat(orphanCount()).isZero();
  }

  /** 계기 ①의 다른 부모 테이블 — 트리거가 섹션에만 달리고 항목에는 안 달린 상태를 잡는다. */
  @Test
  @DisplayName("항목을 지우면 추천 이유 번역 행이 함께 회수된다")
  void deletingItemReclaimsItsTranslation() {
    long sectionId =
        fixtures.insertSection(
            SectionRow.of("section", fixtures.insertTranslation("섹션", "Section")));
    long reasonId = fixtures.insertTranslation("추천 이유", "Reason");
    long itemId =
        fixtures.insertItem(
            ItemRow.of(sectionId, fixtures.insertOpenedAnime("작품", "Anime"), 1)
                .withRecommendationReason(reasonId));

    jdbcTemplate.update("DELETE FROM curation_item WHERE id = ?", itemId);

    assertThat(translationExists(reasonId)).isFalse();
    assertThat(orphanCount()).isZero();
  }

  /**
   * <strong>어드민의 실제 조작 단위인 "섹션 통째 삭제"를 끝까지 따라간다</strong> — 위 케이스들이 못 보는 경로다.
   *
   * <p>위 계기 ① 케이스들은 부모 행 하나를 <em>단독으로</em> {@code DELETE} 한다. 그런데 실제 조작은 항목 여러 개와 섹션을 함께 지우는 한
   * 단위이고, 삭제 원자성은 <strong>앱 트랜잭션이 진다</strong>(연쇄 삭제가 아니다 — 택일 2026-07-26). 즉 이 경로에서 회수가 성립하려면 항목마다
   * 트리거가 각각 발화하고 섹션 트리거도 발화해야 하는데, 그 <strong>합</strong>을 보는 케이스가 없었다.
   *
   * <p>이 경로가 <strong>가장 무증상</strong>이다 — 섹션은 정상적으로 사라지고 화면도 멀쩡한데 번역 행만 남는다. 고아 0 불변식의 목적이 자원 회수가
   * 아니라 탐지 능력 보존이라는 점을 생각하면, 옛 고아가 쌓여 새 고아를 묻는 경로를 열어 두는 셈이다.
   *
   * <p>삭제 순서(항목 → 섹션)는 <strong>제한 삭제 FK가 요구하는 순서</strong>다. 그 순서를 어겼을 때 막히는지는 {@link
   * CurationSchemaConstraintTest}가 진다 — 여기서는 회수 커버리지만 본다.
   */
  @Test
  @DisplayName("항목을 먼저 지우고 섹션을 지우면 관련 번역 행이 전부 회수된다")
  void deletingItemsThenSectionReclaimsEveryTranslation() {
    long sectionTitleId = fixtures.insertTranslation("사라질 섹션", "Doomed section");
    long subtitleId = fixtures.insertTranslation("사라질 부제", "Doomed subtitle");
    long sectionId =
        fixtures.insertSection(SectionRow.of("doomed", sectionTitleId).withSubtitle(subtitleId));
    long firstReasonId = fixtures.insertTranslation("첫째 이유", "First reason");
    long secondReasonId = fixtures.insertTranslation("둘째 이유", "Second reason");
    fixtures.insertItem(
        ItemRow.of(sectionId, fixtures.insertOpenedAnime("작품1", "Anime 1"), 1)
            .withRecommendationReason(firstReasonId));
    fixtures.insertItem(
        ItemRow.of(sectionId, fixtures.insertOpenedAnime("작품2", "Anime 2"), 2)
            .withRecommendationReason(secondReasonId));

    // 앱 트랜잭션이 이 두 문장을 한 단위로 묶는다 — 테스트는 그 안에서 도는 슬라이스 트랜잭션을 그대로 쓴다.
    jdbcTemplate.update("DELETE FROM curation_item WHERE section_id = ?", sectionId);
    jdbcTemplate.update("DELETE FROM curation_section WHERE id = ?", sectionId);

    assertThat(translationExists(sectionTitleId)).isFalse();
    assertThat(translationExists(subtitleId)).isFalse();
    assertThat(translationExists(firstReasonId)).isFalse();
    assertThat(translationExists(secondReasonId)).isFalse();
    assertThat(orphanCount()).isZero();
  }

  /**
   * 계기 ①의 세 번째 부모 — 작품 축도 제목을 번역 포인터로 든다(2026-07-24 리뷰에서 인라인 제목 컬럼을 폐기하고 "큐레이션과 같은 포인터 방식"으로 바꿨다).
   *
   * <p>큐레이션만 보고 트리거를 달면 작품 축이 통째로 새므로 별도 케이스로 둔다.
   */
  @Test
  @DisplayName("작품을 지우면 제목 번역 행이 함께 회수된다")
  void deletingAnimeReclaimsItsTranslation() {
    long titleId = fixtures.insertTranslation("작품 제목", "Anime title");
    long animeId = fixtures.insertAnime(AnimeRow.opened(titleId));

    jdbcTemplate.update("DELETE FROM anime WHERE id = ?", animeId);

    assertThat(translationExists(titleId)).isFalse();
    assertThat(orphanCount()).isZero();
  }

  /**
   * 계기 ② 포인터 교체 — "문구 수정은 해당 언어 컬럼의 제자리 UPDATE이지 행 교체가 아니다"가 규약이지만, 행을 갈아 끼우는 경로가 생기면 옛 행이 남는다.
   *
   * <p>새 행이 살아 있는지도 함께 본다 — 트리거가 OLD가 아니라 NEW를 지우는 실수는 조용한 데이터 파괴다.
   */
  @Test
  @DisplayName("포인터를 다른 번역 행으로 바꾸면 이전 번역 행이 회수된다")
  void replacingPointerReclaimsPreviousTranslation() {
    long oldTitleId = fixtures.insertTranslation("옛 제목", "Old title");
    long sectionId = fixtures.insertSection(SectionRow.of("section", oldTitleId));
    long newTitleId = fixtures.insertTranslation("새 제목", "New title");

    jdbcTemplate.update(
        "UPDATE curation_section SET title_translation_id = ? WHERE id = ?", newTitleId, sectionId);

    assertThat(translationExists(oldTitleId)).isFalse();
    assertThat(translationExists(newTitleId)).isTrue();
    assertThat(orphanCount()).isZero();
  }

  /**
   * 계기 ③ 포인터 NULL화 — nullable 포인터에만 있는 경로이고, 어드민이 부제를 지우는 정상 연산이 곧 이 UPDATE다.
   *
   * <p>{@code IS DISTINCT FROM}이 아니라 {@code <>}로 변경을 판정하면 NULL 비교가 NULL이 되어 이 경로만 조용히 빠진다.
   */
  @Test
  @DisplayName("nullable 포인터를 NULL로 비우면 이전 번역 행이 회수된다")
  void clearingNullablePointerReclaimsPreviousTranslation() {
    long subtitleId = fixtures.insertTranslation("지울 부제", "Subtitle to drop");
    long sectionId =
        fixtures.insertSection(
            SectionRow.of("section", fixtures.insertTranslation("제목", "Title"))
                .withSubtitle(subtitleId));

    jdbcTemplate.update(
        "UPDATE curation_section SET section_subtitle_translation_id = NULL WHERE id = ?",
        sectionId);

    assertThat(translationExists(subtitleId)).isFalse();
    assertThat(orphanCount()).isZero();
  }

  /**
   * 계기 ②·③의 <strong>반대편</strong> — 트리거가 과잉 발화하지 않는지 본다.
   *
   * <p>{@code AFTER UPDATE}에 컬럼 한정({@code UPDATE OF ...})이나 변경 판정이 없으면 slug 개명 같은 무관한 UPDATE가 살아 있는
   * 번역 행을 지우려 든다. 무절 FK가 막아 주지만("트리거가 오작동해도 살아있는 번역 행을 지울 수 없다 — FK가 막고 문장이 에러로 끊긴다") 정상 연산이 에러로
   * 끊기는 것 자체가 회귀다.
   *
   * <p>입력이 순서 재정렬에서 slug 개명으로 바뀐 이유: {@code display_order}가 이 테이블을 떠났다(decisions.md D-71). 트리거가 보는
   * 것은 포인터 컬럼뿐이라 "무관한 UPDATE"라는 성질은 그대로다.
   */
  @Test
  @DisplayName("포인터가 그대로인 UPDATE는 번역 행을 지우지 않는다")
  void unrelatedUpdateKeepsTranslation() {
    long titleId = fixtures.insertTranslation("유지될 제목", "Kept title");
    long sectionId = fixtures.insertSection(SectionRow.of("section", titleId));

    jdbcTemplate.update("UPDATE curation_section SET slug = ? WHERE id = ?", "renamed", sectionId);

    assertThat(translationExists(titleId)).isTrue();
  }

  /**
   * 고아 감사 뷰의 <strong>정상 상태 기대값</strong>을 고정한다.
   *
   * <p>뷰가 살아 있는 행을 고아로 오탐하면(포인터 컬럼을 하나 빠뜨린 뷰 정의) 수동 스윕이 저작 카피를 파괴한다 — 누수보다 나쁜 실패 방향이다.
   */
  @Test
  @DisplayName("정상 편성 상태에서 고아 번역 행은 0이다")
  void healthyFixtureLeavesNoOrphan() {
    long sectionId =
        fixtures.insertSection(
            SectionRow.of("section", fixtures.insertTranslation("섹션", "Section"))
                .withSubtitle(fixtures.insertTranslation("부제", "Subtitle")));
    fixtures.insertItem(
        ItemRow.of(sectionId, fixtures.insertOpenedAnime("작품", "Anime"), 1)
            .withRecommendationReason(fixtures.insertTranslation("이유", "Reason")));

    assertThat(orphanCount()).isZero();
  }

  /** 공유 감사 뷰의 정상 상태 기대값 — 오탐이 없어야 아래 탐지 테스트의 1이 의미를 갖는다. */
  @Test
  @DisplayName("정상 편성 상태에서 공유된 번역 행은 0이다")
  void healthyFixtureLeavesNoSharedTranslation() {
    long sectionId =
        fixtures.insertSection(
            SectionRow.of("section", fixtures.insertTranslation("섹션", "Section")));
    fixtures.insertItem(
        ItemRow.of(sectionId, fixtures.insertOpenedAnime("작품", "Anime"), 1)
            .withRecommendationReason(fixtures.insertTranslation("이유", "Reason")));

    assertThat(sharedCount()).isZero();
  }

  /**
   * 감사 뷰가 실제로 <strong>탐지하는지</strong>를 본다 — 위 두 테스트만 있으면 "항상 0을 돌려주는 빈 뷰"도 통과한다.
   *
   * <p>이 뷰의 존재 이유가 그대로 케이스다: "컬럼별 UNIQUE는 컬럼 간 공유를 막지 못하므로 감사 뷰가 0임을 CI가 단언한다." 섹션 제목과 항목 추천 이유가 한
   * 행을 가리키는 상태를 일부러 만들고 뷰가 1을 세는지 확인한다.
   */
  @Test
  @DisplayName("서로 다른 포인터 컬럼이 한 번역 행을 가리키면 감사 뷰가 잡아낸다")
  void auditViewDetectsCrossColumnSharing() {
    long sharedId = fixtures.insertTranslation("두 곳이 가리키는 텍스트", "Shared text");
    long sectionId = fixtures.insertSection(SectionRow.of("section", sharedId));
    fixtures.insertItem(
        ItemRow.of(sectionId, fixtures.insertOpenedAnime("작품", "Anime"), 1)
            .withRecommendationReason(sharedId));

    assertThat(sharedCount()).isEqualTo(1);
  }

  private boolean translationExists(long translationId) {
    Boolean exists =
        jdbcTemplate.queryForObject(
            "SELECT EXISTS (SELECT 1 FROM translation WHERE id = ?)", Boolean.class, translationId);
    return Boolean.TRUE.equals(exists);
  }

  /** 뷰가 0행이어야 한다는 단언이 잦아 헬퍼로 묶는다. 조회 실패는 -1로 드러나 통과로 위장되지 않는다. */
  private int countOf(String viewName) {
    Integer count = jdbcTemplate.queryForObject("SELECT count(*) FROM " + viewName, Integer.class);
    return count == null ? -1 : count;
  }

  /** 어떤 포인터도 가리키지 않는 번역 행 수 — 회수 누수의 트립와이어. */
  private int orphanCount() {
    return countOf("translation_orphan");
  }

  /** 둘 이상의 포인터가 가리키는 번역 행 수 — 1:1 하한 위반의 트립와이어. */
  private int sharedCount() {
    return countOf("translation_shared");
  }
}
