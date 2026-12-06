package com.yris.core.curation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.params.provider.Arguments.arguments;

import com.yris.core.curation.CurationFixtures.ItemRow;
import com.yris.core.curation.CurationFixtures.SectionRow;
import com.yris.core.testsupport.PostgresDataJpaTest;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * 큐레이션 스키마 불변식 중 <strong>제약으로 표현되는 것</strong>.
 *
 * <p>회수 트리거 거동은 {@link TranslationGarbageCollectionTest}, 트리거·뷰 등록 여부는 {@link
 * TranslationCatalogMetaTest}가 진다.
 *
 * <p>제약 위반은 PostgreSQL에서 트랜잭션을 abort 상태로 만든다 — <strong>한 테스트에 위반 하나만</strong> 둔다(위반 뒤에 이어지는 SQL은
 * 무조건 실패한다). 정리는 {@code @DataJpaTest}의 기본 롤백이 지므로 {@code DatabaseCleaner}를 부르지 않는다 — 부르면 활성 트랜잭션
 * 단언에 걸린다.
 */
@PostgresDataJpaTest
class CurationSchemaConstraintTest {

  /**
   * 게시 순서 유일성 제약의 이름. {@code SET CONSTRAINTS}가 이름을 요구하므로 상수로 든다 — 여기서만 부르는 값이라 마이그레이션이 이름을 바꾸면 이
   * 테스트가 먼저 깨진다(그게 의도다).
   */
  private static final String DISPLAY_ORDER_CONSTRAINT = "curation_published_display_order_key";

  @Autowired private JdbcTemplate jdbcTemplate;

  private CurationFixtures fixtures;

  @BeforeEach
  void setUp() {
    fixtures = new CurationFixtures(jdbcTemplate);
  }

  /**
   * slug가 조회 키·경로 세그먼트·캐시 키의 유일 원천이라 중복은 두 섹션이 같은 URL을 갖는다는 뜻이다.
   *
   * <p>이름으로는 식별이 안 된다 — "같은 형식·같은 이름의 섹션 2개가 정상 편성"이기 때문이다. 유일성을 지는 컬럼은 slug 하나뿐이다.
   */
  @Test
  @DisplayName("섹션 slug는 유일하다")
  void sectionSlugIsUnique() {
    fixtures.insertSection(
        SectionRow.of("now-trending", fixtures.insertTranslation("지금 뜨는", "Trending")));

    assertThatThrownBy(
            () ->
                fixtures.insertSection(
                    SectionRow.of(
                        "now-trending", fixtures.insertTranslation("중복 slug", "Duplicate"))))
        .isInstanceOf(DuplicateKeyException.class);
  }

  /**
   * "결정적 세로 순서가 요구되는 것은 게시분뿐이다" — 같은 순서를 가진 게시 섹션 둘이 생기면 렌더 순서가 조회 계획에 좌우된다.
   *
   * <p>강제 수단이 부분 유니크 <strong>인덱스</strong>에서 전체 UNIQUE <strong>제약</strong>으로 바뀌었다(decisions.md
   * D-71). 걸리는 범위는 그대로다 — 미게시분은 애초에 이 테이블에 행이 없으므로 "게시분에만 걸린다"가 조건절 없이 성립한다.
   */
  @Test
  @DisplayName("게시된 섹션의 display_order는 유일하다")
  void publishedSectionDisplayOrderIsUnique() {
    fixtures.insertPublishedSection(
        SectionRow.of("first", fixtures.insertTranslation("첫째", "First")), 1);
    long secondId =
        fixtures.insertSection(SectionRow.of("second", fixtures.insertTranslation("둘째", "Second")));

    assertThatThrownBy(() -> fixtures.publish(secondId, 1))
        .isInstanceOf(DuplicateKeyException.class);
  }

  /**
   * 게시는 <strong>0..1</strong>이다 — {@code section_id}가 PK라 같은 섹션이 두 자리를 점할 수 없다.
   *
   * <p>이 케이스가 없으면 순서만 다르면 통과하는 중복 게시 행을 아무도 못 막는다. 그러면 한 섹션이 메인에 두 번 나온다.
   */
  @Test
  @DisplayName("같은 섹션을 두 번 게시할 수 없다")
  void sectionCannotBePublishedTwice() {
    long sectionId =
        fixtures.insertPublishedSection(
            SectionRow.of("section", fixtures.insertTranslation("섹션", "Section")), 1);

    assertThatThrownBy(() -> fixtures.publish(sectionId, 2))
        .isInstanceOf(DuplicateKeyException.class);
  }

  /**
   * 전체 유니크를 기각했던 근거가 <strong>소멸했음</strong>을 찍는다.
   *
   * <p>종전 기각 논거는 "status가 키 구성 컬럼이라 게시 전이가 곧 키 이동이고, 그러면 주 연산인 게시가 기본적으로 실패한다"였다. 전이가 {@code
   * UPDATE}가 아니라 {@code INSERT}가 되면서 그 논거가 성립하지 않는다(decisions.md D-71 근거 ②) — 순서만 겹치지 않으면 게시는 단순
   * 삽입이다.
   */
  @Test
  @DisplayName("미게시 섹션을 게시할 때 게시분과 순서가 겹치지 않으면 성공한다")
  void publishingKeepsWorkingWhenOrderDoesNotCollide() {
    fixtures.insertPublishedSection(
        SectionRow.of("published-1", fixtures.insertTranslation("게시1", "P1")), 1);
    long draftId =
        fixtures.insertSection(SectionRow.of("draft-2", fixtures.insertTranslation("초안2", "D2")));

    assertThatCode(() -> fixtures.publish(draftId, 2)).doesNotThrowAnyException();
  }

  /**
   * 게시 철회 = 정책 행 {@code DELETE}다 — 저작 텍스트·편성·{@code slug}는 전부 남는다.
   *
   * <p>이것이 D-71 근거 ③이다: 철회가 <strong>콘텐츠 행</strong> 삭제였다면 전역 D-15 7항(물리 삭제 금지)과 정면으로 만난다. 정책 행이라서
   * 만나지 않는다. 항목이 남아 있어도 철회는 막히지 않는다 — 항목 RESTRICT가 지키는 것은 섹션 자체의 삭제다.
   */
  @Test
  @DisplayName("게시를 철회해도 섹션과 편성은 남는다")
  void unpublishingKeepsSectionAndItems() {
    long sectionId =
        fixtures.insertPublishedSection(
            SectionRow.of("section", fixtures.insertTranslation("섹션", "Section")), 1);
    fixtures.insertItem(ItemRow.of(sectionId, fixtures.insertOpenedAnime("작품", "Anime"), 1));

    jdbcTemplate.update("DELETE FROM curation_published WHERE section_id = ?", sectionId);

    assertThat(countPublishedOf(sectionId)).as("철회 자체가 일어나지 않았다 — 아래 '남는다' 단언이 공허해진다").isZero();
    assertThat(countSections(sectionId)).isEqualTo(1);
    assertThat(countItemsOf(sectionId)).isEqualTo(1);
  }

  /**
   * 게시 행은 섹션을 <strong>붙잡는다</strong>({@code ON DELETE RESTRICT} — ARCH §6 LD-17).
   *
   * <p>연쇄 삭제로 두면 섹션을 지우는 순간 게시 자리가 조용히 비고, 남은 섹션들의 순서에 구멍이 난 채 아무 흔적이 없다. 제한 삭제는 "철회부터 하라"를 강제한다.
   *
   * <p>{@link #sectionWithItemsCannotBeDeleted}와 짝이지만 <strong>다른 FK</strong>다 — 항목 쪽만 테스트하면 게시 쪽
   * FK를 연쇄로 바꿔도 아무 테스트가 깨지지 않는다.
   */
  @Test
  @DisplayName("게시된 섹션은 삭제되지 않는다")
  void publishedSectionCannotBeDeleted() {
    long sectionId =
        fixtures.insertPublishedSection(
            SectionRow.of("section", fixtures.insertTranslation("섹션", "Section")), 1);

    assertThatThrownBy(
            () -> jdbcTemplate.update("DELETE FROM curation_section WHERE id = ?", sectionId))
        .isInstanceOf(DataIntegrityViolationException.class);
  }

  /**
   * {@code DEFERRABLE INITIALLY IMMEDIATE}가 실제로 무엇을 바꾸는지 고정한다(SPEC §4 케이스 #9b) — 이 메서드부터 {@link
   * #itemDisplayOrderRejectsSingleStatementReorder}까지 여섯 케이스가 한 묶음이다.
   *
   * <p>흔한 오해는 "DEFERRABLE이면 트랜잭션 끝까지 미뤄진다"인데 사실이 아니다 — {@code INITIALLY IMMEDIATE}에서 바뀌는 것은 검사 시점이
   * <strong>행 단위 → 문(statement) 단위</strong>로 옮겨지는 것뿐이다. 그래서 <strong>한 문장</strong>으로 쓴 자리 맞바꾸기는
   * {@code SET CONSTRAINTS} 없이 통과하고, 같은 일을 두 문장으로 쪼개면 첫 문장 끝에서 실패한다.
   *
   * <p>이 묶음이 D-71 근거 ①(재정렬 가능성)의 실제 보증 범위다. 없으면 "DEFERRABLE을 붙였으니 재정렬이 된다"가 검증되지 않은 채 남고, 어드민
   * (FDH-56)이 두 문장으로 짜서 운영에서 처음 깨진다.
   */
  @Test
  @DisplayName("게시 순서 맞바꾸기가 한 문장이면 SET CONSTRAINTS 없이 통과한다")
  void singleStatementReorderPassesUnderImmediateChecking() {
    long firstId = publishedSection("first", 1);
    long secondId = publishedSection("second", 2);

    assertThatCode(() -> swapInOneStatement(firstId, secondId)).doesNotThrowAnyException();

    assertThat(displayOrderOf(firstId)).isEqualTo(2);
    assertThat(displayOrderOf(secondId)).isEqualTo(1);
  }

  /**
   * 맞바꾸기와 <strong>다른 연산</strong>인 벌크 밀어내기도 한 문장이면 통과한다(SPEC §4 #9b ②).
   *
   * <p>어드민이 실제로 칠 형태는 자리 교환이 아니라 <strong>중간 삽입에 따른 밀어내기</strong>다 — 뒤쪽 전부가 한 칸씩 밀린다. 맞바꾸기는 두 행만
   * 건드리므로 "n개 행이 동시에 이웃 자리로 이동하는" 이 형태를 대신 찍어 주지 않는다.
   *
   * <p>{@link #itemDisplayOrderRejectsSingleStatementReorder}가 <strong>같은 문장</strong>으로 반대편을 찍는다 —
   * 그 대조가 성립하려면 여기 입력이 밀어내기여야 한다.
   */
  @Test
  @DisplayName("게시 순서 벌크 밀어내기가 한 문장이면 SET CONSTRAINTS 없이 통과한다")
  void singleStatementBulkShiftPassesUnderImmediateChecking() {
    long firstId = publishedSection("first", 1);
    long secondId = publishedSection("second", 2);

    assertThatCode(
            () ->
                jdbcTemplate.update(
                    "UPDATE curation_published SET display_order = display_order + 1"))
        .doesNotThrowAnyException();

    assertThat(displayOrderOf(firstId)).isEqualTo(2);
    assertThat(displayOrderOf(secondId)).isEqualTo(3);
  }

  /**
   * 위 케이스의 반대편 — 같은 맞바꾸기를 두 문장으로 쪼개면 <strong>첫 문장 끝에서</strong> 걸린다.
   *
   * <p>"트랜잭션만 열면 된다"는 오해가 여기서 깨진다. 검사는 커밋이 아니라 문장 경계에서 일어난다.
   */
  @Test
  @DisplayName("게시 순서 맞바꾸기를 두 문장으로 쪼개면 실패한다")
  void splitStatementReorderFailsUnderImmediateChecking() {
    long firstId = publishedSection("first", 1);
    publishedSection("second", 2);

    assertThatThrownBy(() -> setDisplayOrder(firstId, 2)).isInstanceOf(DuplicateKeyException.class);
  }

  /**
   * 여러 문장으로 쪼갠 재정렬을 성립시키는 유일한 수단이 {@code SET CONSTRAINTS ... DEFERRED}다.
   *
   * <p>검사를 트랜잭션 끝으로 미루므로 중간 상태의 중복이 허용된다. 마지막의 {@code IMMEDIATE}는 커밋을 대신해 미뤄 둔 검사를 여기서 터뜨리는 장치다 —
   * 테스트는 롤백으로 닫히므로 커밋 시점 검사를 그냥 두면 아무것도 검증하지 못한다.
   *
   * <p><strong>빈 자리를 경유하지 않는 것이 이 케이스의 조건이다.</strong> 자리 3을 거쳐 도는 3문장(1→3, 2→1, 3→2)은 어느 문장 경계에도
   * 중복이 없어 {@code SET CONSTRAINTS} 없이도 통과한다 — 그건 애초에 DEFERRED가 <em>없을 때</em> 쓰는 우회법이고, 그걸 본문으로 쓰면 이
   * 케이스가 아무것도 검증하지 않는다. 여기 두 문장은 첫 문장 직후 상태가 {@code (2, 2)}라 <strong>DEFERRED가 있어야만</strong> 통과한다.
   *
   * <p>그래서 {@link #splitStatementReorderFailsUnderImmediateChecking}과 입력이 정확히 같고 유일한 차이가 {@code SET
   * CONSTRAINTS}다 — 두 케이스가 짝으로 그 한 줄의 효과만 분리해 낸다.
   */
  @Test
  @DisplayName("SET CONSTRAINTS DEFERRED면 여러 문장 재정렬이 통과한다")
  void deferredCheckingAllowsSplitStatementReorder() {
    long firstId = publishedSection("first", 1);
    long secondId = publishedSection("second", 2);

    assertThatCode(
            () -> {
              jdbcTemplate.execute("SET CONSTRAINTS " + DISPLAY_ORDER_CONSTRAINT + " DEFERRED");
              setDisplayOrder(firstId, 2); // 이 시점의 상태가 (2, 2) — 진짜 중복이다
              setDisplayOrder(secondId, 1);
              jdbcTemplate.execute("SET CONSTRAINTS " + DISPLAY_ORDER_CONSTRAINT + " IMMEDIATE");
            })
        .doesNotThrowAnyException();

    assertThat(displayOrderOf(firstId)).isEqualTo(2);
    assertThat(displayOrderOf(secondId)).isEqualTo(1);
  }

  /**
   * 미루는 것과 <strong>봐주는 것</strong>은 다르다 — DEFERRED에서도 최종 상태의 중복은 차단된다.
   *
   * <p>이 케이스가 없으면 위 세 케이스가 "DEFERRABLE을 붙이면 유일성이 헐거워진다"로도 읽힌다. 유일성은 그대로다.
   */
  @Test
  @DisplayName("SET CONSTRAINTS DEFERRED여도 최종 상태의 중복은 차단된다")
  void deferredCheckingStillRejectsRealDuplicate() {
    publishedSection("first", 1);
    long secondId =
        fixtures.insertSection(SectionRow.of("second", fixtures.insertTranslation("둘째", "Second")));

    jdbcTemplate.execute("SET CONSTRAINTS " + DISPLAY_ORDER_CONSTRAINT + " DEFERRED");
    fixtures.publish(secondId, 1);

    assertThatThrownBy(
            () ->
                jdbcTemplate.execute("SET CONSTRAINTS " + DISPLAY_ORDER_CONSTRAINT + " IMMEDIATE"))
        .isInstanceOf(DataIntegrityViolationException.class);
  }

  /**
   * 위 다섯 케이스의 <strong>대조</strong>(SPEC §4 #9b 대조 · §7 태스크 0b) — 항목 순서의 유일성은 비-DEFERRABLE이라 같은 한 문장도
   * 실패한다.
   *
   * <p>이 케이스가 없으면 위 케이스들이 "PostgreSQL은 원래 문 단위로 검사한다"로 읽힌다. 아니다 — 문 단위 검사는 {@code DEFERRABLE}을 붙였기
   * 때문에 생긴 것이고, 붙이지 않은 제약은 <strong>행 단위 그대로</strong>다. 두 테이블의 순서 유일성이 <strong>재정렬 규약이 다르다</strong>는
   * 것이 이 대조의 내용이고, 그 차이가 어드민(FDH-56) 구현의 전부다.
   *
   * <p>입력은 {@link #singleStatementBulkShiftPassesUnderImmediateChecking}과 같은 벌크 밀어내기다 — 한 문장이라는
   * 조건까지 같고 제약의 {@code DEFERRABLE} 여부만 다르다.
   */
  @Test
  @DisplayName("항목 순서는 비-DEFERRABLE이라 한 문장 벌크 밀어내기도 실패한다")
  void itemDisplayOrderRejectsSingleStatementReorder() {
    long sectionId =
        fixtures.insertSection(
            SectionRow.of("section", fixtures.insertTranslation("섹션", "Section")));
    fixtures.insertItem(ItemRow.of(sectionId, fixtures.insertOpenedAnime("작품1", "Anime 1"), 1));
    fixtures.insertItem(ItemRow.of(sectionId, fixtures.insertOpenedAnime("작품2", "Anime 2"), 2));

    assertThatThrownBy(
            () ->
                jdbcTemplate.update(
                    "UPDATE curation_item SET display_order = display_order + 1 WHERE section_id = ?",
                    sectionId))
        .isInstanceOf(DuplicateKeyException.class);
  }

  /**
   * 게시 순서 제약이 <strong>DEFERRABLE로 선언돼 있는지</strong>를 카탈로그에서 직접 본다.
   *
   * <p>위 여섯 케이스는 전부 거동을 보는데, 거동만 보면 <strong>제약이 통째로 사라진 경우</strong>는 잡아도 {@code DEFERRABLE}만 떨어진
   * 경우는 절반만 잡는다(맞바꾸기·밀어내기 케이스가 빨개지는 것으로 알게 되지만, 그때 읽히는 메시지는 "재정렬이 안 된다"이지 "선언이 바뀌었다"가 아니다). 선언을 직접
   * 단언해 두면 원인이 곧바로 나온다.
   *
   * <p>{@code INITIALLY IMMEDIATE}도 함께 고정한다 — {@code INITIALLY DEFERRED}로 바뀌면 명시적 {@code SET
   * CONSTRAINTS} 없이도 검사가 커밋까지 밀리고, 그러면 {@link #splitStatementReorderFailsUnderImmediateChecking}이
   * 지키는 "문장 경계에서 걸린다"가 소멸한다.
   */
  @Test
  @DisplayName("게시 순서 제약은 DEFERRABLE INITIALLY IMMEDIATE로 선언돼 있다")
  void displayOrderConstraintIsDeferrableInitiallyImmediate() {
    Boolean deferrable =
        jdbcTemplate.queryForObject(
            "SELECT condeferrable FROM pg_constraint WHERE conname = ?",
            Boolean.class,
            DISPLAY_ORDER_CONSTRAINT);
    Boolean initiallyDeferred =
        jdbcTemplate.queryForObject(
            "SELECT condeferred FROM pg_constraint WHERE conname = ?",
            Boolean.class,
            DISPLAY_ORDER_CONSTRAINT);

    assertThat(deferrable).as("DEFERRABLE이 떨어졌다 — 여러 문장 재정렬 수단이 사라진다(D-71 근거 ①)").isTrue();
    assertThat(initiallyDeferred).as("INITIALLY DEFERRED가 됐다 — 검사가 문장 경계가 아니라 커밋까지 밀린다").isFalse();
  }

  /**
   * {@code curation_published}에 <strong>부가 컬럼이 붙지 않았는지</strong>(D-71 되돌릴 조건 ③).
   *
   * <p>{@code unpublished_at} 같은 소프트 삭제 컬럼이 하나 붙는 순간 유일성은 {@code ... WHERE unpublished_at IS NULL}
   * 부분 인덱스로 되돌아가야 하고, 인덱스에는 {@code DEFERRABLE}을 붙일 수 없어 이 분리의 근거 ①②가 함께 사라진다. 게시 이력이 필요해지면 별도
   * append-only 테이블로 뺀다.
   *
   * <p>{@code containsExactlyInAnyOrder}인 이유: 컬럼 추가는 <strong>무증상</strong>이다. 조회도 제약도 멀쩡하고, 설계가 무효가
   * 됐다는 사실만 아무 데도 안 남는다.
   */
  @Test
  @DisplayName("게시 테이블에는 정책 컬럼 4개 외에 아무것도 없다")
  void curationPublishedCarriesNoExtraColumns() {
    assertThat(
            jdbcTemplate.queryForList(
                """
                SELECT column_name
                  FROM information_schema.columns
                 WHERE table_schema = current_schema()
                   AND table_name = 'curation_published'
                """,
                String.class))
        .as("curation_published에 컬럼이 늘거나 줄었다 — D-71 되돌릴 조건 ③을 먼저 읽어라")
        .containsExactlyInAnyOrder("section_id", "display_order", "created_at", "updated_at");
  }

  /**
   * 번역 행 1:1의 <strong>상한</strong>을 강제하는 유일한 수단이 포인터 컬럼 UNIQUE다("상한은 포인터 컬럼별 UNIQUE가 강제하고, 하한(고아 0)은
   * 회수 트리거 + 감사 트립와이어가 진다").
   *
   * <p>공유가 허용되면 한쪽 부모를 지울 때 GC 트리거가 다른 부모가 쓰는 텍스트를 지우려 든다. 무절 FK가 막아 문장이 에러로 끊기지만, 애초에 그 상태를 만들 수
   * 없어야 한다.
   */
  @Test
  @DisplayName("섹션 제목 번역 포인터는 두 섹션이 공유할 수 없다")
  void sectionTitleTranslationPointerIsUnique() {
    long sharedTranslationId = fixtures.insertTranslation("공유 제목", "Shared");
    fixtures.insertSection(SectionRow.of("owner", sharedTranslationId));

    assertThatThrownBy(() -> fixtures.insertSection(SectionRow.of("thief", sharedTranslationId)))
        .isInstanceOf(DuplicateKeyException.class);
  }

  /** nullable 포인터에도 같은 UNIQUE가 붙는지 — NULL 허용과 유일성은 별개 축이라 빠뜨리기 쉽다. */
  @Test
  @DisplayName("섹션 부제 번역 포인터는 두 섹션이 공유할 수 없다")
  void sectionSubtitleTranslationPointerIsUnique() {
    long sharedSubtitleId = fixtures.insertTranslation("공유 부제", "Shared subtitle");
    fixtures.insertSection(
        SectionRow.of("owner", fixtures.insertTranslation("소유", "Owner"))
            .withSubtitle(sharedSubtitleId));

    assertThatThrownBy(
            () ->
                fixtures.insertSection(
                    SectionRow.of("thief", fixtures.insertTranslation("절도", "Thief"))
                        .withSubtitle(sharedSubtitleId)))
        .isInstanceOf(DuplicateKeyException.class);
  }

  /** 항목 축에도 같은 규약이 걸리는지 — 새 저작 필드의 비용이 "포인터 컬럼 + FK + UNIQUE + 트리거 2개"로 고정돼야 한다. */
  @Test
  @DisplayName("항목 추천 이유 번역 포인터는 두 항목이 공유할 수 없다")
  void itemRecommendationReasonPointerIsUnique() {
    long sectionId =
        fixtures.insertSection(
            SectionRow.of("section", fixtures.insertTranslation("섹션", "Section")));
    long firstAnimeId = fixtures.insertOpenedAnime("작품1", "Anime 1");
    long secondAnimeId = fixtures.insertOpenedAnime("작품2", "Anime 2");
    long sharedReasonId = fixtures.insertTranslation("같은 이유", "Same reason");

    fixtures.insertItem(
        ItemRow.of(sectionId, firstAnimeId, 1).withRecommendationReason(sharedReasonId));

    assertThatThrownBy(
            () ->
                fixtures.insertItem(
                    ItemRow.of(sectionId, secondAnimeId, 2)
                        .withRecommendationReason(sharedReasonId)))
        .isInstanceOf(DuplicateKeyException.class);
  }

  /**
   * 같은 작품이 한 섹션에 두 번 실리면 카드가 중복 렌더된다.
   *
   * <p>"응답 배열 순서가 곧 렌더 순서"라 FE가 걸러 줄 자리가 없다 — 중복 배제는 DB 제약({@code UNIQUE(section_id, anime_id)})이
   * 진다.
   */
  @Test
  @DisplayName("한 섹션에 같은 작품을 두 번 편성할 수 없다")
  void itemIsUniquePerSectionAndAnime() {
    long sectionId =
        fixtures.insertSection(
            SectionRow.of("section", fixtures.insertTranslation("섹션", "Section")));
    long animeId = fixtures.insertOpenedAnime("작품", "Anime");
    fixtures.insertItem(ItemRow.of(sectionId, animeId, 1));

    assertThatThrownBy(() -> fixtures.insertItem(ItemRow.of(sectionId, animeId, 2)))
        .isInstanceOf(DuplicateKeyException.class);
  }

  /**
   * 카드 순서도 서버 소유다 — 같은 순서를 가진 항목 둘이 있으면 렌더 순서가 조회 계획에 좌우된다.
   *
   * <p>항목에는 게시 개념이 없으므로(노출은 섹션 ∧ 작품에서 파생) 조건절 없는 전체 {@code UNIQUE(section_id, display_order)}다. 섹션
   * 순서와 달리 <strong>비-DEFERRABLE</strong>이라는 것이 {@link
   * #itemDisplayOrderRejectsSingleStatementReorder}가 지는 나머지 절반이다.
   */
  @Test
  @DisplayName("한 섹션 안에서 항목 display_order는 유일하다")
  void itemDisplayOrderIsUniquePerSection() {
    long sectionId =
        fixtures.insertSection(
            SectionRow.of("section", fixtures.insertTranslation("섹션", "Section")));
    fixtures.insertItem(ItemRow.of(sectionId, fixtures.insertOpenedAnime("작품1", "Anime 1"), 1));

    assertThatThrownBy(
            () ->
                fixtures.insertItem(
                    ItemRow.of(sectionId, fixtures.insertOpenedAnime("작품2", "Anime 2"), 1)))
        .isInstanceOf(DuplicateKeyException.class);
  }

  /**
   * 공백만 든 번역은 "저작됐다"와 "안 됐다" 사이의 <strong>제3의 상태</strong>를 만든다 — 화면엔 빈 줄이 남고 게시 게이트는 통과한다.
   *
   * <p>DB가 지는 i18n 제약은 이 not-blank CHECK 하나뿐이다: "컬럼별 not-blank CHECK만 건다({@code ko_text IS NULL OR
   * length(trim(ko_text)) > 0})."
   *
   * <p>한 조합만 보면 CHECK가 <strong>어느 컬럼에</strong> 걸렸는지 알 수 없다 — {@code ko_text}에만 달고 {@code en_text}를
   * 빠뜨린 마이그레이션이 그대로 통과한다. 공백 형태도 스페이스·탭·빈 문자열이 각각 다른 표현식에 걸리므로 함께 돌린다.
   */
  @ParameterizedTest(name = "ko={0} en={1}")
  @MethodSource("blankTranslationCombinations")
  @DisplayName("번역 언어 컬럼은 NULL이거나 공백이 아닌 문자열이다")
  void translationLanguageColumnRejectsBlank(String koText, String enText) {
    assertThatThrownBy(() -> fixtures.insertTranslation(koText, enText))
        .isInstanceOf(DataIntegrityViolationException.class);
  }

  private static Stream<Arguments> blankTranslationCombinations() {
    return Stream.of(
        arguments("   ", "Blank ko"),
        arguments("\t", "Tab ko"),
        arguments("", "Empty ko"),
        arguments("공백 en", "   "),
        arguments("탭 en", "\t"),
        arguments("빈 문자열 en", ""));
  }

  /**
   * 위 테스트와 <strong>짝</strong>이다 — CHECK가 "공백 금지"까지만이고 "전 언어 필수"로 넘어가지 않았는지 확인한다.
   *
   * <p>"언어 컬럼은 전부 NULL 허용이고 게시 i18n 완전성은 앱 단독 유지 — 언어 컬럼을 NOT NULL로 두지도, CONSTRAINT TRIGGER를 두지도
   * 않는다." ko만 채운 draft를 만들 수 있어야 저작 흐름이 성립한다.
   */
  @Test
  @DisplayName("번역 언어 컬럼은 한쪽만 채운 상태를 허용한다")
  void translationAllowsSingleLanguage() {
    long translationId = fixtures.insertTranslation("한국어만", null);

    String enText =
        jdbcTemplate.queryForObject(
            "SELECT en_text FROM translation WHERE id = ?", String.class, translationId);

    assertThat(enText).isNull();
  }

  /**
   * 섹션 → 항목 FK는 <strong>제한 삭제</strong>다 — 삭제 원자성은 DB가 아니라 앱 트랜잭션이 진다(택일 2026-07-26).
   *
   * <p>연쇄 삭제로 두면 섹션 하나를 잘못 지우는 순간 그 섹션의 편성이 통째로 사라지고 되돌릴 수 없다. 제한 삭제는 그 실수를 DB가 막는다 — 지우려면 항목부터
   * 지우라고 요구하는 것이 곧 확인 절차다.
   *
   * <p>이 케이스가 없으면 나중에 FK를 조용히 연쇄 삭제로 바꿔도 아무 테스트가 깨지지 않는다({@link TranslationGarbageCollectionTest}의
   * 삭제 순서 케이스는 <strong>두 정책 모두에서</strong> 통과한다). 정책을 고정하는 것은 이 케이스뿐이다.
   */
  @Test
  @DisplayName("항목이 남아 있는 섹션은 삭제되지 않는다")
  void sectionWithItemsCannotBeDeleted() {
    long sectionId =
        fixtures.insertSection(
            SectionRow.of("section", fixtures.insertTranslation("섹션", "Section")));
    fixtures.insertItem(ItemRow.of(sectionId, fixtures.insertOpenedAnime("작품", "Anime"), 1));

    assertThatThrownBy(
            () -> jdbcTemplate.update("DELETE FROM curation_section WHERE id = ?", sectionId))
        .isInstanceOf(DataIntegrityViolationException.class);
  }

  /** 전 컬럼 NULL도 허용 범위다 — CHECK는 "값이 있으면 공백이 아니어야 한다"까지만 건다. */
  @Test
  @DisplayName("번역 언어 컬럼은 전부 비어 있는 상태도 허용한다")
  void translationAllowsAllLanguagesNull() {
    long translationId = fixtures.insertTranslation(null, null);

    assertThat(
            jdbcTemplate.queryForObject(
                "SELECT count(*) FROM translation WHERE id = ?", Integer.class, translationId))
        .isEqualTo(1);
  }

  /** 게시 섹션 하나를 세우고 id를 돌려준다 — 재정렬 케이스는 슬러그·번역 내용에 관심이 없다. */
  private long publishedSection(String slug, int displayOrder) {
    return fixtures.insertPublishedSection(
        SectionRow.of(slug, fixtures.insertTranslation(slug + " 제목", slug + " title")),
        displayOrder);
  }

  /**
   * 두 섹션의 자리를 <strong>한 문장</strong>으로 맞바꾼다.
   *
   * <p>{@code CASE}로 쓰는 것이 핵심이다 — 두 {@code UPDATE}로 쪼개면 첫 문장 끝에서 검사가 돌아 실패한다.
   */
  private void swapInOneStatement(long firstId, long secondId) {
    jdbcTemplate.update(
        """
        UPDATE curation_published
           SET display_order = CASE section_id WHEN ? THEN ? ELSE ? END
         WHERE section_id IN (?, ?)
        """,
        firstId,
        displayOrderOf(secondId),
        displayOrderOf(firstId),
        firstId,
        secondId);
  }

  private void setDisplayOrder(long sectionId, int displayOrder) {
    jdbcTemplate.update(
        "UPDATE curation_published SET display_order = ? WHERE section_id = ?",
        displayOrder,
        sectionId);
  }

  private Integer displayOrderOf(long sectionId) {
    return jdbcTemplate.queryForObject(
        "SELECT display_order FROM curation_published WHERE section_id = ?",
        Integer.class,
        sectionId);
  }

  private Integer countSections(long sectionId) {
    return jdbcTemplate.queryForObject(
        "SELECT count(*) FROM curation_section WHERE id = ?", Integer.class, sectionId);
  }

  private Integer countItemsOf(long sectionId) {
    return jdbcTemplate.queryForObject(
        "SELECT count(*) FROM curation_item WHERE section_id = ?", Integer.class, sectionId);
  }

  private Integer countPublishedOf(long sectionId) {
    return jdbcTemplate.queryForObject(
        "SELECT count(*) FROM curation_published WHERE section_id = ?", Integer.class, sectionId);
  }
}
