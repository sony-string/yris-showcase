package com.yris.core.curation;

import static org.assertj.core.api.Assertions.assertThat;

import com.yris.core.DatabaseCleaner;
import com.yris.core.curation.CurationFixtures.AnimeRow;
import com.yris.core.curation.CurationFixtures.ItemRow;
import com.yris.core.curation.CurationFixtures.SectionRow;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Tag;
import io.micrometer.core.instrument.search.MeterNotFoundException;
import java.util.Collection;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

/**
 * 메인 부트스트랩 {@code GET /v1/main} 조회 통합 테스트.
 *
 * <p>이 엔드포인트가 지는 계약은 "게시 섹션 메타 목록과 이어보기를 한 응답으로 조립해 내린다 · optional 인증(로그인이면 이어보기 채움 · 비로그인이면 빈 배열 ·
 * 401 없음)"이다.
 *
 * <p>큐레이션의 쓰기 주체가 어드민(크로스 DB 직접)이라 픽스처는 엔티티가 아니라 SQL로 넣는다({@link CurationFixtures}). 정리는 {@link
 * DatabaseCleaner} — 이 계층은 트랜잭션이 걸리지 않으므로 롤백이 닿지 않는다.
 *
 * <p>단언은 HTTP 응답 본문 기준이다. service 반환값이 아니라 <strong>와이어에 실제로 실린 것</strong>을 봐야 "응답에 노출하지 않는다"류의 계약
 * (내부 id·게시 여부)을 검증할 수 있다.
 */
@CurationIntegrationTest
class MainBootstrapIT {

  private static final String LEAK_COUNTER = "yris.curation.i18n.gate.leak";

  /**
   * 태그로 쓰면 안 되는 키 — 값이 <strong>무한 증식</strong>하는 축이다.
   *
   * <p>한 시점의 섹션 수는 한 줌이어도 어드민 편성이 쌓이면 ID·slug가 단조로 늘어 시계열 카디널리티가 터진다. 사용자·회차 식별자도 같은 이유로 금지다.
   * 스네이크·카멜 두 표기를 함께 막는다 — 어느 쪽으로 실수해도 걸리게.
   */
  private static final String[] FORBIDDEN_TAG_KEYS = {
    "sectionId", "section_id", "slug", "userId", "user_id", "episodeId", "episode_id"
  };

  @Autowired private MockMvcTester mvc;
  @Autowired private JdbcTemplate jdbcTemplate;
  @Autowired private DatabaseCleaner databaseCleaner;
  @Autowired private MeterRegistry meterRegistry;

  private CurationFixtures fixtures;

  @BeforeEach
  void setUp() {
    fixtures = new CurationFixtures(jdbcTemplate);
  }

  @AfterEach
  void tearDown() {
    databaseCleaner.clear();
  }

  /**
   * 정렬 소유자가 서버라는 계약을 찍는다: "섹션·항목 모두 서버가 {@code display_order} 오름차순으로 정렬해 내리고, 응답 배열 순서가 곧 렌더 순서다."
   *
   * <p>삽입 순서와 {@code display_order} 순서를 <strong>일부러 엇갈리게</strong> 뒀다. {@code ORDER BY}가 빠져도 삽입 순서대로
   * 나와 통과하는 것을 막는다.
   */
  @Test
  @DisplayName("게시된 섹션 메타가 display_order 오름차순으로 내려온다")
  void publishedSectionsAreOrderedByDisplayOrder() {
    fixtures.insertPublishedSection(
        SectionRow.of("second", fixtures.insertTranslation("둘째 섹션", "Second")), 20);
    fixtures.insertPublishedSection(
        SectionRow.of("first", fixtures.insertTranslation("첫째 섹션", "First")), 10);

    assertThat(mvc.get().uri("/v1/main").param("lang", "ko"))
        .hasStatusOk()
        .bodyJson()
        .extractingPath("$.guideSections[*].slug")
        .asArray()
        .containsExactly("first", "second");
  }

  /**
   * 게시 철회가 서빙에 반영된다 — 철회 = {@code curation_published} 행 {@code DELETE}(decisions.md D-71).
   *
   * <p>철회 뒤에도 섹션 행·저작 텍스트·편성은 전부 남아 있는데 응답에서만 사라지는 것이 이 설계의 요점이다. 종전 컬럼 모델에서는 철회 경로 자체가 미결이었다 — 이
   * 케이스가 그 미결이 닫혔음을 찍는다.
   *
   * <p>{@code CurationSchemaConstraintTest}의 철회 케이스는 <strong>DB 쪽</strong>(행이 남는가)을 보고, 이 케이스는
   * <strong>서빙 쪽</strong>(응답에서 빠지는가)을 본다. 둘 다 없으면 철회가 반쪽만 검증된다.
   */
  @Test
  @DisplayName("게시를 철회하면 섹션이 부트스트랩에서 사라진다")
  void unpublishingRemovesSectionFromBootstrap() {
    long sectionId =
        fixtures.insertPublishedSection(
            SectionRow.of("retired", fixtures.insertTranslation("철회될 섹션", "Retired")), 1);
    fixtures.insertPublishedSection(
        SectionRow.of("kept", fixtures.insertTranslation("남는 섹션", "Kept")), 2);

    jdbcTemplate.update("DELETE FROM curation_published WHERE section_id = ?", sectionId);

    assertThat(mvc.get().uri("/v1/main").param("lang", "ko"))
        .hasStatusOk()
        .bodyJson()
        .extractingPath("$.guideSections[*].slug")
        .asArray()
        .containsExactly("kept");
    assertThat(
            jdbcTemplate.queryForObject(
                "SELECT count(*) FROM curation_section WHERE id = ?", Integer.class, sectionId))
        .as("철회는 정책 행만 지운다 — 섹션 자체는 남아야 한다")
        .isEqualTo(1);
  }

  /**
   * 섹션 메타의 필드 집합을 양쪽에서 고정한다 — 있어야 할 4개와 <strong>있으면 안 되는 3개</strong>.
   *
   * <p>없어야 하는 쪽의 근거: "{@code id}는 내부 PK·FK 대상일 뿐 응답에 노출하지 않는다(조회 키는 {@code slug})", "{@code
   * items[]}는 부트스트랩 응답에 없다(섹션별 조회로 분리)", {@code publishStatus}는 <strong>섹션 축에 존재하지 않는 개념</strong>이다
   * — 게시는 컬럼 값이 아니라 {@code curation_published} 행의 존재이고(decisions.md D-71), 응답에 도달한 섹션은 정의상 전부 게시분이라
   * 실을 값 자체가 없다.
   */
  @Test
  @DisplayName("섹션 메타는 slug·title·displayOrder·itemCount를 싣고 내부 id는 노출하지 않는다")
  void sectionMetaExposesSlugNotInternalId() {
    long sectionId =
        fixtures.insertPublishedSection(
            SectionRow.of("now-trending", fixtures.insertTranslation("지금 뜨는", "Trending")), 1);
    fixtures.insertItem(ItemRow.of(sectionId, fixtures.insertOpenedAnime("작품", "Anime"), 1));

    MvcTestResult result = mvc.get().uri("/v1/main").param("lang", "ko").exchange();

    assertThat(result).hasStatusOk();
    assertThat(result)
        .bodyJson()
        .extractingPath("$.guideSections[0].slug")
        .isEqualTo("now-trending");
    assertThat(result).bodyJson().extractingPath("$.guideSections[0].title").isEqualTo("지금 뜨는");
    assertThat(result).bodyJson().extractingPath("$.guideSections[0].displayOrder").isEqualTo(1);
    assertThat(result).bodyJson().extractingPath("$.guideSections[0].itemCount").isEqualTo(1);
    assertThat(result).bodyJson().doesNotHavePath("$.guideSections[0].id");
    assertThat(result).bodyJson().doesNotHavePath("$.guideSections[0].items");
    assertThat(result).bodyJson().doesNotHavePath("$.guideSections[0].publishStatus");
  }

  /**
   * 미게시 섹션 제외 — 게시 판정이 <strong>드라이빙 테이블의 행 존재</strong>라는 것을 찍는다(decisions.md D-71).
   *
   * <p>조회에 게시 조건절이 <strong>없다</strong>. {@code curation_published}를 드라이빙으로 삼으므로 미게시 섹션은 조인에 진입조차 하지
   * 않는다 — 이 케이스가 지키는 것은 "{@code WHERE}를 빠뜨렸는지"가 아니라 "드라이빙을 {@code curation_section}으로 되돌리지 않았는지"다.
   *
   * <p>부수 효과가 크다: "미게시 섹션은 애초에 {@code slug}가 내려가지 않아 items 조회 자체가 발생하지 않는다."
   */
  @Test
  @DisplayName("미게시 섹션은 guideSections에 포함되지 않는다")
  void unpublishedSectionIsExcluded() {
    fixtures.insertPublishedSection(
        SectionRow.of("visible", fixtures.insertTranslation("보임", "Visible")), 1);
    fixtures.insertSection(SectionRow.of("hidden", fixtures.insertTranslation("숨김", "Hidden")));

    assertThat(mvc.get().uri("/v1/main").param("lang", "ko"))
        .hasStatusOk()
        .bodyJson()
        .extractingPath("$.guideSections[*].slug")
        .asArray()
        .containsExactly("visible");
  }

  /** 부제가 있는 정상 경로 — 아래 두 null 케이스가 "그냥 항상 null"로 통과하지 않게 하는 대조군이다. */
  @Test
  @DisplayName("부제가 저작돼 있으면 요청 언어로 해소된다")
  void sectionSubtitleIsResolved() {
    fixtures.insertPublishedSection(
        SectionRow.of("with-subtitle", fixtures.insertTranslation("제목", "Title"))
            .withSubtitle(fixtures.insertTranslation("부제", "Subtitle")),
        1);

    assertThat(mvc.get().uri("/v1/main").param("lang", "ko"))
        .hasStatusOk()
        .bodyJson()
        .extractingPath("$.guideSections[0].sectionSubtitle")
        .isEqualTo("부제");
  }

  /**
   * 부제 <strong>포인터 자체가 NULL</strong>인 경우(미저작).
   *
   * <p>번역 조인이 LEFT여야 성립한다: "INNER면 {@code section_subtitle_translation_id}·{@code
   * recommendation_reason_translation_id}가 NULL인 정상 행이 전량 소거된다."
   */
  @Test
  @DisplayName("부제 포인터가 없으면 sectionSubtitle이 null로 내려간다")
  void missingSubtitlePointerBecomesNull() {
    fixtures.insertPublishedSection(
        SectionRow.of("no-subtitle", fixtures.insertTranslation("제목", "Title")), 1);

    assertThat(mvc.get().uri("/v1/main").param("lang", "ko"))
        .hasStatusOk()
        .bodyJson()
        .extractingPath("$.guideSections[0].sectionSubtitle")
        .isNull();
  }

  /**
   * 포인터는 있는데 <strong>요청 언어 컬럼만</strong> 비어 있는 경우 — 위 케이스와 실패 모드가 다르다.
   *
   * <p>여기서 섹션이 사라지면 게시 완전성 불변식을 부제에까지 잘못 적용한 것이다. 그 범위는 명시적으로 좁혀져 있다: "적용 대상은 {@code
   * title_translation_id} 포인터뿐이다. 이 범위를 명시하지 않으면 부제를 ko만 채운 섹션이 published일 때 섹션 전체가 서빙에서 조용히 제외되는
   * 오독이 성립한다."
   */
  @Test
  @DisplayName("부제의 요청 언어 컬럼이 비어 있어도 섹션은 남고 sectionSubtitle만 null이 된다")
  void subtitleLanguageGapKeepsSectionAlive() {
    fixtures.insertPublishedSection(
        SectionRow.of("ko-only-subtitle", fixtures.insertTranslation("제목", "Title"))
            .withSubtitle(fixtures.insertTranslation("한국어 부제", null)),
        1);

    MvcTestResult result = mvc.get().uri("/v1/main").param("lang", "en").exchange();

    assertThat(result).hasStatusOk();
    assertThat(result)
        .bodyJson()
        .extractingPath("$.guideSections[*].slug")
        .asArray()
        .containsExactly("ko-only-subtitle");
    assertThat(result).bodyJson().extractingPath("$.guideSections[0].sectionSubtitle").isNull();
  }

  /**
   * {@code itemCount}는 스켈레톤 예약 수단이라 <strong>실제 카드 수와 같은 화이트리스트</strong>로 세야 한다 — "같은 화이트리스트(작품
   * {@code publish_status}=opened)로 세어 스켈레톤 예약 수와 실제 카드 수가 일치하게 한다."
   *
   * <p>비공개 작품까지 세면 예약한 자리보다 카드가 적게 도착해 레이아웃이 반대 방향으로 흔들린다. 한 섹션에 공개·비공개를 섞어 그 차이를 만든다.
   */
  @Test
  @DisplayName("itemCount는 게시된 작품만 센다")
  void itemCountCountsOpenedAnimeOnly() {
    long sectionId =
        fixtures.insertPublishedSection(
            SectionRow.of("mixed", fixtures.insertTranslation("섞임", "Mixed")), 1);
    long openedAnimeId = fixtures.insertOpenedAnime("공개 작품", "Opened");
    long closedAnimeId =
        fixtures.insertAnime(AnimeRow.closed(fixtures.insertTranslation("비공개 작품", "Closed")));
    fixtures.insertItem(ItemRow.of(sectionId, openedAnimeId, 1));
    fixtures.insertItem(ItemRow.of(sectionId, closedAnimeId, 2));

    assertThat(mvc.get().uri("/v1/main").param("lang", "ko"))
        .hasStatusOk()
        .bodyJson()
        .extractingPath("$.guideSections[0].itemCount")
        .isEqualTo(1);
  }

  /**
   * 항목이 0건인 게시 섹션이 <strong>목록에 남는지</strong>.
   *
   * <p>작품 게시 조건을 조인 ON 절이 아니라 {@code WHERE}로 올리면 무너진다: "그 순간 항목이 0건인 게시 섹션의 items가 섹션째 증발하고 부트스트랩
   * {@code itemCount} 서브쿼리 카운트가 실제와 달라진다." 그러면 빈 섹션 숨김이 FE 렌더 규칙이라는 분업도 깨진다 — "제외 주체가 조용히 DB로
   * 내려간다."
   */
  @Test
  @DisplayName("항목이 0건인 게시 섹션도 itemCount 0으로 남는다")
  void emptyPublishedSectionSurvivesWithZeroItemCount() {
    fixtures.insertPublishedSection(
        SectionRow.of("empty", fixtures.insertTranslation("빈 섹션", "Empty")), 1);

    MvcTestResult result = mvc.get().uri("/v1/main").param("lang", "ko").exchange();

    assertThat(result).hasStatusOk();
    assertThat(result)
        .bodyJson()
        .extractingPath("$.guideSections[*].slug")
        .asArray()
        .containsExactly("empty");
    assertThat(result).bodyJson().extractingPath("$.guideSections[0].itemCount").isEqualTo(0);
  }

  /**
   * 언어 해소가 조인 조건이 아니라 <strong>SELECT 절의 컬럼 선택</strong>이라는 것을 찍는다 — "언어 선택은 {@code lang} 파라미터를 컬럼에
   * 매핑한다({@code ko}→{@code ko_text}, {@code en}→{@code en_text})."
   *
   * <p>한쪽 언어로만 테스트하면 컬럼을 하드코딩해도 통과한다.
   */
  @Test
  @DisplayName("lang=en이면 섹션 제목이 영어로 해소된다")
  void englishRequestResolvesEnglishTitle() {
    fixtures.insertPublishedSection(
        SectionRow.of("bilingual", fixtures.insertTranslation("한국어 제목", "English title")), 1);

    assertThat(mvc.get().uri("/v1/main").param("lang", "en"))
        .hasStatusOk()
        .bodyJson()
        .extractingPath("$.guideSections[0].title")
        .isEqualTo("English title");
  }

  /**
   * {@code lang}이 <strong>필수</strong>라는 것. 기본값(예: ko)으로 흡수하면 영어 사용자가 조용히 한국어를 받는다.
   *
   * <p>검증 위치가 웹 경계여야 한다는 것도 함께 걸린다: "형식 검증은 Request DTO에서 {@code @Valid}로 — entity에 깔면 검증이 persist
   * 직전으로 밀려 400이 500으로 샘."
   */
  @Test
  @DisplayName("lang이 없으면 400 ProblemDetail로 거부한다")
  void missingLangIsRejected() {
    assertThat(mvc.get().uri("/v1/main"))
        .hasStatus(HttpStatus.BAD_REQUEST)
        .hasContentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON);
  }

  /**
   * 화이트리스트({@code en|ko})라는 것.
   *
   * <p>{@code jp}는 형식상 유효한 ISO 639-1 2자라 "길이 2" 검증만으로는 통과한다. 그 상태로 내려가면 매핑할 컬럼이 없어 500이 된다.
   */
  @Test
  @DisplayName("lang이 en·ko 밖의 값이면 400 ProblemDetail로 거부한다")
  void unsupportedLangIsRejected() {
    assertThat(mvc.get().uri("/v1/main").param("lang", "jp"))
        .hasStatus(HttpStatus.BAD_REQUEST)
        .hasContentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON);
  }

  /** 게시 섹션 0은 오류가 아니라 정상 응답이다 — FE가 큐레이션 영역을 안내 없이 비우는 근거가 이 200 + 빈 배열이다. */
  @Test
  @DisplayName("게시 섹션이 하나도 없으면 빈 배열을 200으로 내린다")
  void noPublishedSectionYieldsEmptyArray() {
    assertThat(mvc.get().uri("/v1/main").param("lang", "ko"))
        .hasStatusOk()
        .bodyJson()
        .extractingPath("$.guideSections")
        .asArray()
        .isEmpty();
  }

  /**
   * optional 인증 — 토큰이 없어도 <strong>401이 아니고</strong> 필드는 존재한다: "비로그인이면 빈 배열이고 필드 자체는 항상 존재한다."
   *
   * <p>필드가 아예 빠지면 FE 스키마가 하드 실패하므로 "비어 있음"과 "없음"의 구분이 곧 계약이다.
   *
   * <p>로그인 쪽 대응 케이스는 <strong>없다</strong> — 이어보기 원천 이력 테이블의 형태·보존기간이 FDH-28 소유이고 아직 도착하지 않았다. 그 스키마가
   * 오면 여기에 로그인 케이스를 추가한다.
   */
  @Test
  @DisplayName("비로그인 요청도 401이 아니라 빈 recentlyViewedGuides를 받는다")
  void anonymousRequestGetsEmptyRecentlyViewedGuides() {
    fixtures.insertPublishedSection(
        SectionRow.of("section", fixtures.insertTranslation("섹션", "Section")), 1);

    assertThat(mvc.get().uri("/v1/main").param("lang", "ko"))
        .hasStatusOk()
        .bodyJson()
        .extractingPath("$.recentlyViewedGuides")
        .asArray()
        .isEmpty();
  }

  /**
   * optional 인증의 <strong>반대편</strong> — 헤더가 붙어도 이 엔드포인트는 인증을 <em>요구</em>하지 않는다.
   *
   * <p>위 케이스는 헤더가 <em>없는</em> 쪽만 본다. 그것만으로는 "인증을 아예 안 보는 구현"과 "optional로 보는 구현"이 구별되지 않는다 —
   * optional 인증에서 실제로 갈리는 지점은 <strong>헤더가 붙었을 때</strong>다. 헤더가 붙었다는 이유만으로 401·403이 나가면 비로그인 하한 안전이
   * 깨진다.
   *
   * <p><strong>유효 토큰 케이스는 아직 없다.</strong> 토큰 발급·검증이 auth 슬라이스 소유이고 도착하지 않았다. 여기서 고정하는 것은 그보다 앞선 계약
   * — "인증 헤더의 존재 자체가 이 공개 조회를 거부 사유로 만들지 않는다"까지다.
   */
  // STUB(FDH-28): 서명이 깨졌거나 만료된 토큰의 상태 코드(401 vs 무시하고 200)가 미결 ·
  // 회수조건: auth 필터가 develop에 도착하면 그 결정에 맞춰 케이스를 추가한다.
  @Test
  @DisplayName("Authorization 헤더가 붙어도 401이 아니라 200으로 응답한다")
  void requestWithAuthorizationHeaderIsNotRejected() {
    fixtures.insertPublishedSection(
        SectionRow.of("section", fixtures.insertTranslation("섹션", "Section")), 1);

    MvcTestResult result =
        mvc.get()
            .uri("/v1/main")
            .param("lang", "ko")
            .header(HttpHeaders.AUTHORIZATION, "Bearer not-a-real-token")
            .exchange();

    assertThat(result).hasStatusOk();
    assertThat(result)
        .bodyJson()
        .extractingPath("$.guideSections[*].slug")
        .asArray()
        .containsExactly("section");
    // 이어보기 원천이 아직 없으니 채워질 수는 없다 — 필드 존재와 200이 이 케이스가 지는 전부다.
    assertThat(result).bodyJson().extractingPath("$.recentlyViewedGuides").asArray().isEmpty();
  }

  /**
   * 게시 게이트 누수 관측 — 게시 i18n 완전성을 DB가 강제하지 않으므로 이 지점이 <strong>유일한 관측점</strong>이다: "이 슬라이스에는 게이트가 새는
   * 것을 막을 수단이 없고, ERROR 로그 + 카운터가 유일한 관측점이다."
   *
   * <p>두 가지를 함께 요구한다: ① 결손 섹션이 응답에서 빠지고 ② 카운터가 오른다. ①만 하면 섹션이 조용히 증발해 아무도 모르고, ②만 하면 제목이 null인 섹션이
   * 그대로 내려가 FE Zod가 본문 전체를 죽인다.
   *
   * <p>정상 섹션을 함께 둬서 "누수 하나 때문에 응답 전체가 죽지 않는다"도 같이 찍는다. 카운터는 컨텍스트 공유라 절대값이 아니라 <strong>증분</strong>으로
   * 본다.
   */
  @Test
  @DisplayName("제목 번역이 결손된 게시 섹션은 응답에서 제외되고 누수 카운터가 오른다")
  void titleTranslationGapExcludesSectionAndIncrementsLeakCounter() {
    fixtures.insertPublishedSection(
        SectionRow.of("healthy", fixtures.insertTranslation("정상 섹션", "Healthy")), 1);
    fixtures.insertPublishedSection(
        SectionRow.of("leaked", fixtures.insertTranslation(null, "English only")), 2);

    double before = leakCount("ko");

    assertThat(mvc.get().uri("/v1/main").param("lang", "ko"))
        .hasStatusOk()
        .bodyJson()
        .extractingPath("$.guideSections[*].slug")
        .asArray()
        .containsExactly("healthy");

    assertThat(leakCount("ko")).isEqualTo(before + 1);
  }

  /**
   * 태그 금지 규약을 <strong>기계가</strong> 지킨다.
   *
   * <p>위 케이스는 {@code reason}·{@code lang}으로 <em>조회</em>만 하므로, 구현이 거기에 {@code slug}를 하나 더 달아도 그대로
   * 통과한다 — 규약이 주석에만 남는다. 카디널리티 폭발은 프로덕션에서만 드러나고 그때는 이미 지표 스토리지가 부풀어 있다. 그래서 등록된 미터의 <strong>태그 키 집합
   * 자체</strong>를 본다.
   *
   * <p>{@code sectionId}·{@code slug}는 어드민 편성이 쌓일수록 값이 단조 증식해 금지 대상이다. 어느 섹션이 샜는지는 ERROR 로그 본문 +
   * {@code traceId}로 식별한다 — 지표는 발생 여부·추세만 본다.
   */
  @Test
  @DisplayName("누수 카운터는 reason·lang 외의 태그를 달지 않는다")
  void leakCounterCarriesOnlyBoundedTags() {
    fixtures.insertPublishedSection(
        SectionRow.of("leaked", fixtures.insertTranslation(null, "English only")), 1);

    mvc.get().uri("/v1/main").param("lang", "ko").exchange();

    Collection<Counter> counters = meterRegistry.find(LEAK_COUNTER).counters();
    assertThat(counters).as("누수 카운터가 등록되지 않았다 — 관측점이 통째로 비어 있다").isNotEmpty();
    for (Counter counter : counters) {
      // 정확히 2개가 아니라 '있어야 할 것 + 없어야 할 것'으로 본다 — 공통 태그(service 등)는
      // 레지스트리가 전역으로 붙이는 것이라 이 카운터의 계약이 아니다.
      assertThat(counter.getId().getTags())
          .as("%s 의 태그", counter.getId().getName())
          .extracting(Tag::getKey)
          .contains("reason", "lang")
          .doesNotContain(FORBIDDEN_TAG_KEYS);
    }
  }

  /** 안전·멱등 GET. 조회가 상태를 남기면(조회수 증가 등) 두 번째 호출부터 결과가 갈린다. */
  @Test
  @DisplayName("같은 조회를 반복해도 결과가 같고 부작용이 없다")
  void repeatedReadsAreIdempotent() {
    fixtures.insertPublishedSection(
        SectionRow.of("stable", fixtures.insertTranslation("안정", "Stable")), 1);

    for (int attempt = 0; attempt < 2; attempt++) {
      assertThat(mvc.get().uri("/v1/main").param("lang", "ko"))
          .hasStatusOk()
          .bodyJson()
          .extractingPath("$.guideSections[*].slug")
          .asArray()
          .containsExactly("stable");
    }
  }

  /**
   * 누수 카운터의 현재 값. 아직 한 번도 발화하지 않았으면 미터가 등록조차 안 돼 있어 0으로 읽는다.
   *
   * <p>태그로 {@code reason}·{@code lang}만 쓰는 것이 계약이다 — "{@code sectionId}·{@code slug}는 태그로 쓰지 않는다.
   * 어드민 편성이 늘수록 증식하는 값이라 카디널리티 규약 위반이다." 그래서 여기서도 그것으로 조회하지 않는다.
   */
  private double leakCount(String lang) {
    try {
      return meterRegistry
          .get(LEAK_COUNTER)
          .tag("reason", "section_title_translation_missing")
          .tag("lang", lang)
          .counter()
          .count();
    } catch (MeterNotFoundException notRegisteredYet) {
      return 0d;
    }
  }
}
