package com.yris.core.curation;

import static org.assertj.core.api.Assertions.assertThat;

import com.yris.core.DatabaseCleaner;
import com.yris.core.curation.CurationFixtures.AnimeRow;
import com.yris.core.curation.CurationFixtures.ItemRow;
import com.yris.core.curation.CurationFixtures.SectionRow;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.search.MeterNotFoundException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

/**
 * 섹션별 카드 {@code GET /v1/curation-sections/{slug}/items} 조회 통합 테스트.
 *
 * <p><strong>이 스위트가 지키는 핵심은 조인 타입이다.</strong> 작품 게시 조건을 어디에 두느냐가 계약을 통째로 바꾼다: "작품 게시 조건은 {@code
 * WHERE}가 아니라 {@code anime} LEFT JOIN의 {@code ON} 절에 둔다. {@code WHERE a.publish_status='opened'}로
 * 옮기면 매칭 실패 행의 값이 NULL이라 술어가 거짓이 되어 LEFT JOIN이 INNER JOIN으로 붕괴한다." 번역 조인도 마찬가지다 — "INNER면 추천 이유가
 * NULL인 정상 행이 전량 소거된다." 두 실패 모드를 각각 케이스로 갈라 뒀다.
 *
 * <p>{@code yris.asset.base-url}을 테스트가 못박는 이유: 커버 URL 조립이 서버 몫이라 기대 문자열을 쓰려면 base가 결정돼 있어야 한다.
 */
@CurationIntegrationTest
class CurationSectionItemsIT {

  private static final String ITEMS_URI = "/v1/curation-sections/{slug}/items";

  /** 게시 게이트 누수 지표. 섹션 축(부트스트랩)과 작품 축(여기)이 같은 이름을 공유하고 {@code reason}으로 갈린다. */
  private static final String LEAK_COUNTER = "yris.curation.i18n.gate.leak";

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
   * 항목 정렬도 서버 소유다 — 되돌릴 수단이 FE에 아예 없다: "{@code CurationItem}에는 순서 필드를 두지 않는다(FE가 쓰지 않는 정렬 키는 소비자 0인
   * 필드다)."
   *
   * <p>삽입 순서와 {@code display_order}를 엇갈리게 둬서 {@code ORDER BY} 누락이 통과하지 못하게 한다.
   */
  @Test
  @DisplayName("항목이 display_order 오름차순으로 내려온다")
  void itemsAreOrderedByDisplayOrder() {
    long sectionId = publishedSection("section");
    fixtures.insertItem(ItemRow.of(sectionId, fixtures.insertOpenedAnime("둘째", "Second"), 20));
    fixtures.insertItem(ItemRow.of(sectionId, fixtures.insertOpenedAnime("첫째", "First"), 10));

    assertThat(mvc.get().uri(ITEMS_URI, "section").param("lang", "ko"))
        .hasStatusOk()
        .bodyJson()
        .extractingPath("$.items[*].title")
        .asArray()
        .containsExactly("첫째", "둘째");
  }

  /**
   * 카드 필드 집합을 양쪽에서 고정한다 — required 3 + nullable 3이 전부이고 그 밖은 없다.
   *
   * <p>정렬 키가 실리면 FE가 그것으로 정렬·분기할 여지가 생겨 "정렬 소유자 = 서버"가 무너진다. 값이 있는 카드를 써서 nullable 3개가 <em>매핑은
   * 되는지</em>도 함께 본다.
   */
  @Test
  @DisplayName("카드는 required 3필드와 nullable 3필드를 싣고 정렬 키는 싣지 않는다")
  void itemCarriesRequiredAndNullableFieldsOnly() {
    long sectionId = publishedSection("section");
    long animeId =
        fixtures.insertAnime(
            AnimeRow.opened(fixtures.insertTranslation("작품", "Anime"))
                .withCoverAssetKey("covers/anime.jpg")
                .withOptionalFields("action", 12));
    fixtures.insertItem(
        ItemRow.of(sectionId, animeId, 1)
            .withRecommendationReason(fixtures.insertTranslation("추천 이유", "Reason")));

    MvcTestResult result = mvc.get().uri(ITEMS_URI, "section").param("lang", "ko").exchange();

    assertThat(result).hasStatusOk();
    assertThat(result)
        .bodyJson()
        .extractingPath("$.items[0].animeId")
        .convertTo(Long.class)
        .isEqualTo(animeId);
    assertThat(result).bodyJson().extractingPath("$.items[0].title").isEqualTo("작품");
    assertThat(result).bodyJson().extractingPath("$.items[0].genreCode").isEqualTo("action");
    assertThat(result).bodyJson().extractingPath("$.items[0].totalEpisodes").isEqualTo(12);
    assertThat(result)
        .bodyJson()
        .extractingPath("$.items[0].recommendationReason")
        .isEqualTo("추천 이유");
    assertThat(result).bodyJson().doesNotHavePath("$.items[0].displayOrder");
    assertThat(result).bodyJson().doesNotHavePath("$.items[0].id");
  }

  /**
   * 커버 URL 조립이 <strong>서버에서 1회</strong>만 일어난다: "service가 {@code anime.cover_asset_key}(S3 키)에 BE 배포
   * 설정 base를 붙여 절대 URL로 내린다. base concat 1회뿐이고 FE는 관여하지 않는다."
   *
   * <p>이 조립을 FE로 미루면 asset base env 종속이 되살아나고, base가 바뀔 때 FE 재배포가 필요해진다. 기대 문자열은 base와 키 사이 슬래시
   * 처리까지 함께 못박는다.
   */
  @Test
  @DisplayName("coverAssetUrl은 저장된 S3 키에 배포 설정 base를 붙인 절대 URL이다")
  void coverAssetUrlIsAssembledOnTheServer() {
    long sectionId = publishedSection("section");
    long animeId =
        fixtures.insertAnime(
            AnimeRow.opened(fixtures.insertTranslation("작품", "Anime"))
                .withCoverAssetKey("covers/anime.jpg"));
    fixtures.insertItem(ItemRow.of(sectionId, animeId, 1));

    assertThat(mvc.get().uri(ITEMS_URI, "section").param("lang", "ko"))
        .hasStatusOk()
        .bodyJson()
        .extractingPath("$.items[0].coverAssetUrl")
        .isEqualTo("https://cdn.test.example/covers/anime.jpg");
  }

  /**
   * 비공개 작품 카드는 <strong>응답에 도달하지 않는다</strong>(FE가 거르는 것이 아니다) — "조회 시점 화이트리스트 조인에서 이미 제외돼 응답에 도달하지
   * 않는다."
   *
   * <p>공개 카드를 함께 둬서 "조인이 통째로 비는" 방식으로 통과하지 못하게 한다.
   */
  @Test
  @DisplayName("미게시 작품을 가리키는 항목은 응답에 도달하지 않는다")
  void closedAnimeItemIsExcluded() {
    long sectionId = publishedSection("section");
    fixtures.insertItem(ItemRow.of(sectionId, fixtures.insertOpenedAnime("공개", "Opened"), 1));
    long closedAnimeId =
        fixtures.insertAnime(AnimeRow.closed(fixtures.insertTranslation("비공개", "Closed")));
    fixtures.insertItem(ItemRow.of(sectionId, closedAnimeId, 2));

    assertThat(mvc.get().uri(ITEMS_URI, "section").param("lang", "ko"))
        .hasStatusOk()
        .bodyJson()
        .extractingPath("$.items[*].title")
        .asArray()
        .containsExactly("공개");
  }

  /**
   * 편성이 아예 비어 있는 게시 섹션은 <strong>404가 아니라 빈 items</strong>다 — "게시 섹션 자체는 항목이 0건이 되더라도 {@code items:
   * []}로 응답에 남는다."
   *
   * <p>{@code curation_item} 조인이 INNER면 이 섹션이 조회 결과에서 사라져 404로 오인된다. 섹션의 존재 여부와 카드 유무는 다른 축이다.
   */
  @Test
  @DisplayName("항목이 하나도 없는 게시 섹션은 빈 items로 응답한다")
  void publishedSectionWithoutItemsRespondsWithEmptyArray() {
    publishedSection("empty");

    assertThat(mvc.get().uri(ITEMS_URI, "empty").param("lang", "ko"))
        .hasStatusOk()
        .bodyJson()
        .extractingPath("$.items")
        .asArray()
        .isEmpty();
  }

  /**
   * 위와 같은 결과, <strong>다른 원인</strong> — 항목은 있는데 그 작품이 전부 비공개인 경우.
   *
   * <p>이쪽을 무너뜨리는 것은 작품 게시 조건을 ON 절에서 WHERE로 옮기는 실수다. 두 케이스를 갈라 둬야 어느 조인이 붕괴했는지가 실패 메시지에서 드러난다.
   */
  @Test
  @DisplayName("항목의 작품이 전부 미게시여도 섹션은 빈 items로 남는다")
  void sectionWithOnlyClosedAnimeRespondsWithEmptyArray() {
    long sectionId = publishedSection("all-closed");
    long closedAnimeId =
        fixtures.insertAnime(AnimeRow.closed(fixtures.insertTranslation("비공개", "Closed")));
    fixtures.insertItem(ItemRow.of(sectionId, closedAnimeId, 1));

    assertThat(mvc.get().uri(ITEMS_URI, "all-closed").param("lang", "ko"))
        .hasStatusOk()
        .bodyJson()
        .extractingPath("$.items")
        .asArray()
        .isEmpty();
  }

  /**
   * nullable degrade — 선택 필드가 비어도 카드는 살아남는다.
   *
   * <p>미저작이 정상 케이스다: "{@code recommendation_reason_translation_id}가 NULL인 행(미저작)은 정상 케이스다. LEFT
   * JOIN이라 해당 필드만 {@code null}로 내려가고 항목이 소거되지 않는다(INNER면 전량 소거)." 이 도메인에서 가장 흔한 회귀 지점이다.
   */
  @Test
  @DisplayName("추천 이유가 저작되지 않은 항목도 나머지 필드로 정상 응답한다")
  void itemWithoutRecommendationReasonSurvives() {
    long sectionId = publishedSection("section");
    fixtures.insertItem(ItemRow.of(sectionId, fixtures.insertOpenedAnime("작품", "Anime"), 1));

    MvcTestResult result = mvc.get().uri(ITEMS_URI, "section").param("lang", "ko").exchange();

    assertThat(result).hasStatusOk();
    assertThat(result).bodyJson().extractingPath("$.items[0].title").isEqualTo("작품");
    assertThat(result).bodyJson().extractingPath("$.items[0].recommendationReason").isNull();
    assertThat(result).bodyJson().extractingPath("$.items[0].genreCode").isNull();
    assertThat(result).bodyJson().extractingPath("$.items[0].totalEpisodes").isNull();
  }

  /**
   * 위와 다른 결손 — 포인터는 있는데 <strong>요청 언어 컬럼만</strong> 비어 있다.
   *
   * <p>항목이 사라지면 게시 완전성 불변식을 추천 이유에까지 잘못 적용한 것이다(적용 대상은 섹션 제목 포인터 하나뿐이다). 작품 제목이 정상 해소되는지 함께 봐서 "행
   * 전체가 null이 된" 상태와 구분한다.
   */
  @Test
  @DisplayName("추천 이유의 요청 언어 컬럼이 비어 있으면 그 필드만 null이 된다")
  void recommendationReasonLanguageGapDegradesFieldOnly() {
    long sectionId = publishedSection("section");
    fixtures.insertItem(
        ItemRow.of(sectionId, fixtures.insertOpenedAnime("작품", "Anime"), 1)
            .withRecommendationReason(fixtures.insertTranslation("한국어 이유", null)));

    MvcTestResult result = mvc.get().uri(ITEMS_URI, "section").param("lang", "en").exchange();

    assertThat(result).hasStatusOk();
    assertThat(result).bodyJson().extractingPath("$.items[0].title").isEqualTo("Anime");
    assertThat(result).bodyJson().extractingPath("$.items[0].recommendationReason").isNull();
  }

  /**
   * 저작 텍스트(추천 이유)와 소싱 텍스트(작품 제목)가 <strong>둘 다</strong> 요청 언어를 따르는지.
   *
   * <p>두 값의 원천 포인터가 다르므로({@code curation_item} 쪽과 {@code anime} 쪽) 한쪽만 언어 분기를 적용하는 실수가 가능하다.
   */
  @Test
  @DisplayName("lang=en이면 작품 제목과 추천 이유가 영어로 해소된다")
  void englishRequestResolvesEnglishTexts() {
    long sectionId = publishedSection("section");
    fixtures.insertItem(
        ItemRow.of(sectionId, fixtures.insertOpenedAnime("한국어 제목", "English title"), 1)
            .withRecommendationReason(fixtures.insertTranslation("한국어 이유", "English reason")));

    MvcTestResult result = mvc.get().uri(ITEMS_URI, "section").param("lang", "en").exchange();

    assertThat(result).hasStatusOk();
    assertThat(result).bodyJson().extractingPath("$.items[0].title").isEqualTo("English title");
    assertThat(result)
        .bodyJson()
        .extractingPath("$.items[0].recommendationReason")
        .isEqualTo("English reason");
  }

  /**
   * 미게시 섹션은 slug를 알아도 열리지 않는다 — "미존재/미게시 slug → 404(방어적)".
   *
   * <p>부트스트랩이 미게시 섹션의 slug를 안 주므로 정상 흐름에서는 도달하지 않지만, slug가 URL이라 손으로 칠 수 있다. 여기서 200 + 빈 items를 주면
   * 미게시 편성의 존재가 노출된다.
   *
   * <p>이 쿼리는 드라이빙이 {@code curation_section}이라(조회 키 {@code slug}가 거기 있다) 게시 판정을 {@code
   * curation_published} <strong>INNER JOIN</strong>이 진다 — 게시 행이 없으면 0행이고, 0행이 곧 404다.
   */
  @Test
  @DisplayName("미게시 섹션의 slug로 부르면 404다")
  void unpublishedSectionSlugIsNotFound() {
    fixtures.insertSection(SectionRow.of("hidden", fixtures.insertTranslation("숨김", "Hidden")));

    assertThat(mvc.get().uri(ITEMS_URI, "hidden").param("lang", "ko"))
        .hasStatus(HttpStatus.NOT_FOUND)
        .hasContentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON);
  }

  /** 위와 같은 404, 다른 원인(행 자체가 없음) — "게시 상태 때문"과 "존재하지 않음"이 같은 응답으로 수렴하는지 본다. */
  @Test
  @DisplayName("존재하지 않는 slug로 부르면 404다")
  void unknownSlugIsNotFound() {
    assertThat(mvc.get().uri(ITEMS_URI, "no-such-section").param("lang", "ko"))
        .hasStatus(HttpStatus.NOT_FOUND)
        .hasContentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON);
  }

  /** 양 엔드포인트가 같은 {@code lang} 검증을 진다 — 한쪽에만 걸면 나머지 엔드포인트가 무검증으로 샌다. */
  @Test
  @DisplayName("lang이 없으면 400 ProblemDetail로 거부한다")
  void missingLangIsRejected() {
    publishedSection("section");

    assertThat(mvc.get().uri(ITEMS_URI, "section"))
        .hasStatus(HttpStatus.BAD_REQUEST)
        .hasContentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON);
  }

  /** 존재하는 섹션에 대고 잘못된 {@code lang}을 보낸다 — 400이 404보다 먼저 걸리는지(웹 경계 검증) 확인하는 자리이기도 하다. */
  @Test
  @DisplayName("lang이 en·ko 밖의 값이면 400 ProblemDetail로 거부한다")
  void unsupportedLangIsRejected() {
    publishedSection("section");

    assertThat(mvc.get().uri(ITEMS_URI, "section").param("lang", "jp"))
        .hasStatus(HttpStatus.BAD_REQUEST)
        .hasContentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON);
  }

  /** 안전·멱등 GET. FE가 실패한 섹션 하나만 재시도할 수 있는 근거가 이 성질이다. */
  @Test
  @DisplayName("같은 조회를 반복해도 결과가 같고 부작용이 없다")
  void repeatedReadsAreIdempotent() {
    long sectionId = publishedSection("section");
    fixtures.insertItem(ItemRow.of(sectionId, fixtures.insertOpenedAnime("작품", "Anime"), 1));

    for (int attempt = 0; attempt < 2; attempt++) {
      assertThat(mvc.get().uri(ITEMS_URI, "section").param("lang", "ko"))
          .hasStatusOk()
          .bodyJson()
          .extractingPath("$.items[*].title")
          .asArray()
          .containsExactly("작품");
    }
  }

  /**
   * 작품 제목 결손은 <strong>추천 이유 결손과 다른 부류</strong>다 — required 필드라 degrade가 없다.
   *
   * <p>응답을 바꾸지 않는 것이 계약이다(다른 언어로 대체 렌더하지 않는다 · 카드를 빼면 부트스트랩 {@code itemCount}와 어긋난다). 그래서 이 케이스가
   * 지키는 것은 응답 형태가 아니라 <strong>관측</strong>이다: 기록이 없으면 이 사건은 서버에서 200 한 줄로만 보이고, 실제 증상(FE Zod throw로
   * 그 섹션이 죽는 것)은 다른 시스템에서만 드러나 고칠 대상을 특정할 수 없다.
   *
   * <p>정상 카드를 함께 둬서 "누수 하나 때문에 섹션의 나머지 카드가 사라지지 않는다"도 같이 찍는다. 카운터는 컨텍스트 공유라 절대값이 아니라 증분으로 본다.
   */
  @Test
  @DisplayName("작품 제목의 요청 언어 컬럼이 비면 title은 null로 나가고 누수 카운터가 오른다")
  void animeTitleLanguageGapIsObserved() {
    long sectionId = publishedSection("section");
    fixtures.insertItem(ItemRow.of(sectionId, fixtures.insertOpenedAnime("정상", "Healthy"), 1));
    fixtures.insertItem(ItemRow.of(sectionId, fixtures.insertOpenedAnime("한국어만", null), 2));

    double before = animeTitleLeakCount("en");

    MvcTestResult result = mvc.get().uri(ITEMS_URI, "section").param("lang", "en").exchange();

    assertThat(result).hasStatusOk();
    assertThat(result)
        .bodyJson()
        .extractingPath("$.items[*].title")
        .asArray()
        .containsExactly("Healthy", null);
    assertThat(animeTitleLeakCount("en")).isEqualTo(before + 1);
  }

  /** 섹션 제목 누수와 같은 지표를 쓰되 {@code reason}으로 갈린다 — 축이 둘이라 집계도 둘로 갈려야 한다. */
  private double animeTitleLeakCount(String lang) {
    try {
      return meterRegistry
          .get(LEAK_COUNTER)
          .tag("reason", "anime_title_translation_missing")
          .tag("lang", lang)
          .counter()
          .count();
    } catch (MeterNotFoundException notRegisteredYet) {
      return 0d;
    }
  }

  /** 대부분의 케이스는 섹션의 세부 컬럼이 아니라 "게시된 섹션이 이 slug로 하나 있다"만 필요로 한다. */
  private long publishedSection(String slug) {
    return fixtures.insertPublishedSection(
        SectionRow.of(slug, fixtures.insertTranslation("섹션 " + slug, "Section " + slug)), 1);
  }
}
