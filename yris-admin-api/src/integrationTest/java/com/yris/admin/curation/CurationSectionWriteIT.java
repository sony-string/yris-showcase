package com.yris.admin.curation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import com.yris.admin.DatabaseCleaner;
import com.yris.admin.curation.CurationFixtures.AnimeSpec;
import com.yris.admin.curation.CurationFixtures.SectionSpec;
import com.yris.admin.testsupport.AdminSessionTestSupport;
import com.yris.admin.testsupport.PostgresSpringBootTest;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

/**
 * 섹션 저작 세 조작(생성·저장·삭제)을 <strong>실제 core 스키마 위에서</strong> 돌린다.
 *
 * <p>여기서 확인하는 것 대부분이 «응답이 뭐라고 했는가»가 아니라 <strong>DB에 무엇이 남았는가</strong>다. 저장은 요청이 곧 전체 상태이므로 목록에서 빠진
 * 행이 실제로 사라져야 하고, 그때 딸린 번역 행까지 회수되지 않으면 스키마가 0으로 두는 고아가 는다 — 응답만 보면 그 누수가 전부 초록으로 보인다.
 *
 * <p>가드 둘(게시 중 슬러그 변경·게시 중 삭제)은 실제로 게시된 행이 있어야 재현된다. 게시는 어드민 계약으로도 세울 수 있지만 여기서는 픽스처로 심는다 — 검사 대상
 * 조작 앞에 다른 조작을 끼우면 실패가 어느 쪽 것인지 갈리지 않는다.
 */
@PostgresSpringBootTest
@AutoConfigureMockMvc
@TestPropertySource(properties = "yris.asset.base-url=https://cdn.test")
class CurationSectionWriteIT {

  private static final long ONE_PIECE_ID = 21L;
  private static final long BLEACH_ID = 22L;
  private static final long NARUTO_ID = 23L;
  private static final long MISSING_SECTION_ID = 999_999L;

  private static final OffsetDateTime BASE_TIME =
      OffsetDateTime.of(2026, 8, 1, 0, 0, 0, 0, ZoneOffset.UTC);

  @Autowired private MockMvcTester mvc;

  @Autowired
  @Qualifier("coreDataSource")
  private DataSource coreDataSource;

  @BeforeEach
  @AfterEach
  void clearFixtures() {
    new DatabaseCleaner(new JdbcTemplate(coreDataSource)).clear();
  }

  @Nested
  @DisplayName("생성")
  class Create {

    /** 화면이 이 응답으로 편집기를 바로 연다 — 그래서 생성은 식별자만이 아니라 본문째 돌아온다. */
    @Test
    @DisplayName("보관 상태로 만들고 본문째 200으로 돌려준다")
    void createsArchivedSectionAndAnswersWithBody() {
      CurationFixtures.insertAnime(
          core(),
          ONE_PIECE_ID,
          new AnimeSpec("원피스", "ONE PIECE", "covers/one-piece.jpg", "adventure", 1100, true));

      assertThat(
              post(
                  """
                  {"slug": "beginner-friendly",
                   "title": {"ko": "입문용", "en": "Beginner friendly"},
                   "subtitle": {"ko": "처음 보는 사람에게", "en": null},
                   "items": [{"animeId": 21,
                              "recommendationReason": {"ko": "길지만 쉽다", "en": null}}]}
                  """))
          .hasStatusOk()
          .bodyJson()
          .satisfies(
              body -> {
                assertThat(body).extractingPath("$.sectionId").isNotNull();
                assertThat(body).extractingPath("$.slug").isEqualTo("beginner-friendly");
                assertThat(body).extractingPath("$.title.ko").isEqualTo("입문용");
                assertThat(body).extractingPath("$.title.en").isEqualTo("Beginner friendly");
                assertThat(body).extractingPath("$.subtitle.ko").isEqualTo("처음 보는 사람에게");
                assertThat(body).extractingPath("$.subtitle.en").isNull();
                assertThat(body).extractingPath("$.publishedOrder").as("갓 만든 섹션은 보관 상태다").isNull();
                assertThat(body).extractingPath("$.updatedAt").isNotNull();
                assertThat(body).extractingPath("$.items[0].animeId").isEqualTo(21);
                assertThat(body).extractingPath("$.items[0].displayTitle").isEqualTo("원피스");
                assertThat(body)
                    .extractingPath("$.items[0].coverUrl")
                    .isEqualTo("https://cdn.test/covers/one-piece.jpg");
                assertThat(body).extractingPath("$.items[0].displayOrder").isEqualTo(1);
                assertThat(body)
                    .extractingPath("$.items[0].recommendationReason.ko")
                    .isEqualTo("길지만 쉽다");
              });

      long sectionId = sectionIdOf("beginner-friendly");
      assertThat(CurationFixtures.countRows(core(), "curation_published")).isZero();
      assertThat(itemRows(sectionId))
          .extracting(ItemRow::animeId, ItemRow::displayOrder, ItemRow::reasonKo)
          .containsExactly(tuple(ONE_PIECE_ID, 1, "길지만 쉽다"));
      assertThat(CurationFixtures.orphanTranslationCount(core())).isZero();
    }

    /** 슬러그는 조회 키이자 경로 세그먼트라 겹치면 다른 값을 고르는 수밖에 없다 — 고쳐 쓰라는 400과 다음 행동이 다르다. */
    @Test
    @DisplayName("이미 쓰이는 슬러그면 409 slug-conflict다")
    void rejectsDuplicateSlug() {
      CurationFixtures.insertSection(core(), "beginner-friendly", "입문용");

      assertThat(
              post(
                  """
              {"slug": "beginner-friendly", "title": {"ko": "다른 이름"}}
              """))
          .hasStatus(HttpStatus.CONFLICT)
          .bodyJson()
          .extractingPath("$.type")
          .isEqualTo("slug-conflict");

      assertThat(CurationFixtures.countRows(core(), "curation_section")).isEqualTo(1);
    }

    /** 페이징 없는 조회를 계약으로 만드는 값이라, 스무 개째 다음은 만들지 못한다. */
    @Test
    @DisplayName("섹션이 이미 스무 개면 스물한 번째 생성은 400이다")
    void rejectsCreationBeyondSectionLimit() {
      for (int ordinal = 1; ordinal <= 20; ordinal++) {
        CurationFixtures.insertSection(
            core(), "section-%02d".formatted(ordinal), "섹션 %02d".formatted(ordinal));
      }

      assertThat(
              post(
                  """
              {"slug": "one-too-many", "title": {"ko": "스물한 번째"}}
              """))
          .hasStatus(HttpStatus.BAD_REQUEST)
          .bodyJson()
          .extractingPath("$.type")
          .isEqualTo("invalid-request");

      assertThat(CurationFixtures.countRows(core(), "curation_section")).isEqualTo(20);
    }
  }

  @Nested
  @DisplayName("저장")
  class Save {

    /** 제목·부제·항목·이유가 한 요청에 실려 오고, 그 전부가 한 트랜잭션으로 맞춰진다. */
    @Test
    @DisplayName("제목·부제·항목·이유 변경이 한 번에 반영되고 빈 바디 200이다")
    void appliesEveryAuthoredFieldAtOnce() {
      insertThreeAnime();
      long sectionId = insertAuthoredSection();

      assertThat(
              put(
                  sectionId,
                  """
                  {"slug": "beginner-friendly",
                   "title": {"ko": "새 제목", "en": "New title"},
                   "subtitle": {"ko": "새 부제", "en": "New subtitle"},
                   "items": [{"animeId": 23, "recommendationReason": {"ko": "새로 넣음"}},
                             {"animeId": 21, "recommendationReason": {"ko": "이유를 고침"}}]}
                  """))
          .hasStatusOk()
          .bodyText()
          .isEmpty();

      SectionRow section = sectionRow(sectionId);
      assertThat(section.titleKo()).isEqualTo("새 제목");
      assertThat(section.titleEn()).isEqualTo("New title");
      assertThat(section.subtitleKo()).isEqualTo("새 부제");
      assertThat(section.subtitleEn()).isEqualTo("New subtitle");
      assertThat(section.updatedAt()).as("보관 목록의 정렬 축이라 저장이 시각을 밀어야 한다").isAfter(at(1).toInstant());
      assertThat(itemRows(sectionId))
          .extracting(ItemRow::animeId, ItemRow::displayOrder, ItemRow::reasonKo)
          .containsExactly(tuple(NARUTO_ID, 1, "새로 넣음"), tuple(ONE_PIECE_ID, 2, "이유를 고침"));
      assertThat(CurationFixtures.orphanTranslationCount(core())).isZero();
    }

    /** 목록에서 빠진 행은 물리 삭제다 — 딸린 추천 이유 번역까지 함께 사라져야 고아가 늘지 않는다. */
    @Test
    @DisplayName("목록에서 뺀 항목은 이유 번역 행까지 사라진다")
    void removesDroppedItemsWithTheirReasonTranslations() {
      insertThreeAnime();
      long sectionId = insertAuthoredSection();
      long translationCountBefore = CurationFixtures.countRows(core(), "translation");

      assertThat(
              put(
                  sectionId,
                  """
                  {"slug": "beginner-friendly",
                   "title": {"ko": "입문용"},
                   "subtitle": {"ko": "처음 보는 사람에게"},
                   "items": [{"animeId": 21, "recommendationReason": {"ko": "길지만 쉽다"}}]}
                  """))
          .hasStatusOk();

      assertThat(itemRows(sectionId)).extracting(ItemRow::animeId).containsExactly(ONE_PIECE_ID);
      assertThat(reasonTexts()).containsExactly("길지만 쉽다");
      assertThat(CurationFixtures.countRows(core(), "translation"))
          .as("빠진 항목 하나만큼 번역 행이 줄어든다")
          .isEqualTo(translationCountBefore - 1);
      assertThat(CurationFixtures.orphanTranslationCount(core())).isZero();
    }

    /** 부제 지우기는 포인터 해제다 — 옛 번역 행은 DB 회수 트리거가 함께 지운다. */
    @Test
    @DisplayName("부제를 두 언어 다 지우면 포인터가 풀리고 번역 행도 회수된다")
    void detachesSubtitleAndReclaimsItsTranslation() {
      insertThreeAnime();
      long sectionId = insertAuthoredSection();

      assertThat(
              put(
                  sectionId,
                  """
                  {"slug": "beginner-friendly",
                   "title": {"ko": "입문용"},
                   "subtitle": {"ko": null, "en": null},
                   "items": []}
                  """))
          .hasStatusOk();

      SectionRow section = sectionRow(sectionId);
      assertThat(section.subtitleTranslationId()).isNull();
      assertThat(section.subtitleKo()).isNull();
      assertThat(CurationFixtures.orphanTranslationCount(core())).isZero();
    }

    /** 항목의 작품 실존은 DB가 최종 방어다 — 선조회가 없으므로 FK 위반이 계약 슬러그로 풀려야 한다. */
    @Test
    @DisplayName("없는 작품을 실으면 FK 위반이 400 invalid-request로 풀린다")
    void mapsMissingAnimeToInvalidRequest() {
      insertThreeAnime();
      long sectionId = insertAuthoredSection();

      assertThat(
              put(
                  sectionId,
                  """
                  {"slug": "beginner-friendly",
                   "title": {"ko": "입문용"},
                   "items": [{"animeId": 999999}]}
                  """))
          .hasStatus(HttpStatus.BAD_REQUEST)
          .bodyJson()
          .satisfies(
              body -> {
                assertThat(body).extractingPath("$.type").isEqualTo("invalid-request");
                assertThat(body)
                    .extractingPath("$.detail")
                    .asString()
                    .as("제약 이름으로 갈라야 다른 400과 섞이지 않는다")
                    .contains("missing anime");
              });

      assertThat(itemRows(sectionId))
          .as("한 트랜잭션이라 지운 행도 되살아난다")
          .extracting(ItemRow::animeId)
          .containsExactly(ONE_PIECE_ID, BLEACH_ID);
    }

    /** 게시 중 키가 흔들리면 소비 측 조회·캐시 키가 함께 흔들린다 — 보관으로 돌린 뒤에만 바꾼다. */
    @Test
    @DisplayName("게시 중 섹션의 슬러그를 바꾸면 409 section-published다")
    void rejectsSlugChangeWhilePublished() {
      long sectionId = CurationFixtures.insertSection(core(), "beginner-friendly", "입문용");
      CurationFixtures.publish(core(), sectionId, 1);

      assertThat(
              put(
                  sectionId,
                  """
              {"slug": "renamed", "title": {"ko": "입문용"}}
              """))
          .hasStatus(HttpStatus.CONFLICT)
          .bodyJson()
          .extractingPath("$.type")
          .isEqualTo("section-published");

      assertThat(sectionRow(sectionId).slug()).isEqualTo("beginner-friendly");
    }

    /**
     * 보관 섹션끼리도 슬러그는 하나뿐이다.
     *
     * <p>여기서 갈리는 것이 두 409다 — 게시 중 변경은 «지금은 못 바꾼다»라 보관으로 돌리면 풀리고, 이 충돌은 «이 값은 남이 쓴다»라 다른 값을 골라야 풀린다.
     * 화면의 다음 행동이 달라지므로 슬러그가 섞이면 안 된다.
     */
    @Test
    @DisplayName("남이 쓰는 슬러그로 저장하면 409 slug-conflict이고 섹션은 그대로다")
    void rejectsSlugTakenByAnotherSection() {
      CurationFixtures.insertSection(core(), "beginner-friendly", "입문용");
      long sectionId = CurationFixtures.insertSection(core(), "hidden-gems", "숨은 명작");

      assertThat(
              put(
                  sectionId,
                  """
              {"slug": "beginner-friendly", "title": {"ko": "숨은 명작"}}
              """))
          .hasStatus(HttpStatus.CONFLICT)
          .bodyJson()
          .extractingPath("$.type")
          .isEqualTo("slug-conflict");

      assertThat(sectionRow(sectionId).slug()).isEqualTo("hidden-gems");
      assertThat(CurationFixtures.countRows(core(), "curation_section")).isEqualTo(2);
    }

    @Test
    @DisplayName("보관 섹션의 슬러그 변경은 200으로 통과한다")
    void allowsSlugChangeWhileArchived() {
      long sectionId = CurationFixtures.insertSection(core(), "beginner-friendly", "입문용");

      assertThat(
              put(
                  sectionId,
                  """
              {"slug": "renamed", "title": {"ko": "입문용"}}
              """))
          .hasStatusOk();

      assertThat(sectionRow(sectionId).slug()).isEqualTo("renamed");
    }

    /** 화면 목록이 낡았다는 신호다 — 빈 성공으로 접으면 어드민은 저장된 줄 안다. */
    @Test
    @DisplayName("없는 섹션에 저장하면 404 not-found다")
    void reportsMissingSectionOnSave() {
      assertThat(
              put(
                  MISSING_SECTION_ID,
                  """
              {"slug": "renamed", "title": {"ko": "입문용"}}
              """))
          .hasStatus(HttpStatus.NOT_FOUND)
          .bodyJson()
          .extractingPath("$.type")
          .isEqualTo("not-found");
    }
  }

  @Nested
  @DisplayName("삭제")
  class Delete {

    @Test
    @DisplayName("보관 섹션은 딸린 번역 행까지 함께 사라진다")
    void deletesArchivedSectionWithItsTranslations() {
      insertThreeAnime();
      long sectionId = insertAuthoredSection();

      assertThat(delete(sectionId)).hasStatusOk().bodyText().isEmpty();

      assertThat(CurationFixtures.countRows(core(), "curation_section")).isZero();
      assertThat(CurationFixtures.countRows(core(), "curation_item")).isZero();
      assertThat(CurationFixtures.countRows(core(), "translation")).as("작품 제목 셋만 남는다").isEqualTo(3);
      assertThat(CurationFixtures.orphanTranslationCount(core())).isZero();
    }

    /** 사전 판정으로 막는다 — DB의 RESTRICT는 최후 방어라 거기까지 가면 슬러그 없는 5xx가 된다. */
    @Test
    @DisplayName("게시 중 섹션의 삭제는 409 section-published다")
    void rejectsDeleteWhilePublished() {
      long sectionId = CurationFixtures.insertSection(core(), "beginner-friendly", "입문용");
      CurationFixtures.publish(core(), sectionId, 1);

      assertThat(delete(sectionId))
          .hasStatus(HttpStatus.CONFLICT)
          .bodyJson()
          .extractingPath("$.type")
          .isEqualTo("section-published");

      assertThat(CurationFixtures.countRows(core(), "curation_section")).isEqualTo(1);
    }

    @Test
    @DisplayName("없는 섹션을 지우면 404 not-found다")
    void reportsMissingSectionOnDelete() {
      assertThat(delete(MISSING_SECTION_ID))
          .hasStatus(HttpStatus.NOT_FOUND)
          .bodyJson()
          .extractingPath("$.type")
          .isEqualTo("not-found");
    }
  }

  @Nested
  @DisplayName("실패 응답 형태")
  class FailureShape {

    /** 슬러그가 분기 기준이고 나머지 네 칸이 사람이 읽을 진단이다 — 둘 중 하나가 빠지면 계약이 반쪽이다. */
    @Test
    @DisplayName("실패는 카탈로그 슬러그를 실은 RFC 9457 문서로 나간다")
    void answersFailureAsProblemDetail() {
      CurationFixtures.insertSection(core(), "beginner-friendly", "입문용");

      MvcTestResult result =
          post(
              """
          {"slug": "beginner-friendly", "title": {"ko": "다른 이름"}}
          """);

      assertThat(result)
          .hasStatus(HttpStatus.CONFLICT)
          .hasContentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON);
      assertThat(result)
          .bodyJson()
          .satisfies(
              body -> {
                assertThat(body).extractingPath("$.type").isEqualTo("slug-conflict");
                assertThat(body).extractingPath("$.title").isEqualTo("Conflict");
                assertThat(body).extractingPath("$.status").isEqualTo(409);
                assertThat(body).extractingPath("$.detail").asString().isNotBlank();
              });
    }
  }

  /** 섹션 한 벌의 저작 상태 — 저장이 무엇을 바꿨는지는 응답이 아니라 이 행이 말한다. */
  private record SectionRow(
      String slug,
      String titleKo,
      String titleEn,
      String subtitleKo,
      String subtitleEn,
      Long subtitleTranslationId,
      Instant updatedAt) {}

  /** 섹션에 실린 항목 한 줄. */
  private record ItemRow(long animeId, int displayOrder, String reasonKo, String reasonEn) {}

  private void insertThreeAnime() {
    CurationFixtures.insertAnime(core(), ONE_PIECE_ID, "원피스");
    CurationFixtures.insertAnime(core(), BLEACH_ID, "블리치");
    CurationFixtures.insertAnime(core(), NARUTO_ID, "나루토");
  }

  /** 제목·부제·항목 둘이 이미 저작돼 있는 보관 섹션. */
  private long insertAuthoredSection() {
    long sectionId =
        CurationFixtures.insertSection(
            core(), new SectionSpec("beginner-friendly", "입문용", null, "처음 보는 사람에게", null, at(1)));
    CurationFixtures.insertItem(core(), sectionId, ONE_PIECE_ID, 1, "길지만 쉽다", null);
    CurationFixtures.insertItem(core(), sectionId, BLEACH_ID, 2, "액션이 좋다", null);
    return sectionId;
  }

  private long sectionIdOf(String slug) {
    return core()
        .sql("SELECT id FROM curation_section WHERE slug = :slug")
        .param("slug", slug)
        .query(Long.class)
        .single();
  }

  private SectionRow sectionRow(long sectionId) {
    return core()
        .sql(
            """
            SELECT s.slug, t.ko_text, t.en_text, st.ko_text, st.en_text,
                   s.section_subtitle_translation_id, s.updated_at
              FROM curation_section s
              JOIN translation t ON t.id = s.title_translation_id
              LEFT JOIN translation st ON st.id = s.section_subtitle_translation_id
             WHERE s.id = :sectionId
            """)
        .param("sectionId", sectionId)
        .query(
            (rs, rowNum) ->
                new SectionRow(
                    rs.getString(1),
                    rs.getString(2),
                    rs.getString(3),
                    rs.getString(4),
                    rs.getString(5),
                    rs.getObject(6, Long.class),
                    rs.getObject(7, OffsetDateTime.class).toInstant()))
        .single();
  }

  private List<ItemRow> itemRows(long sectionId) {
    return core()
        .sql(
            """
            SELECT i.anime_id, i.display_order, rt.ko_text, rt.en_text
              FROM curation_item i
              LEFT JOIN translation rt ON rt.id = i.recommendation_reason_translation_id
             WHERE i.section_id = :sectionId
             ORDER BY i.display_order
            """)
        .param("sectionId", sectionId)
        .query(
            (rs, rowNum) ->
                new ItemRow(rs.getLong(1), rs.getInt(2), rs.getString(3), rs.getString(4)))
        .list();
  }

  private List<String> reasonTexts() {
    return core()
        .sql(
            """
            SELECT rt.ko_text
              FROM curation_item i
              JOIN translation rt ON rt.id = i.recommendation_reason_translation_id
             ORDER BY i.section_id, i.display_order
            """)
        .query(String.class)
        .list();
  }

  private MvcTestResult post(String body) {
    return mvc.post()
        .uri("/v1/curations")
        .session(session())
        .contentType(MediaType.APPLICATION_JSON)
        .content(body)
        .exchange();
  }

  private MvcTestResult put(long sectionId, String body) {
    return mvc.put()
        .uri("/v1/curations/%d".formatted(sectionId))
        .session(session())
        .contentType(MediaType.APPLICATION_JSON)
        .content(body)
        .exchange();
  }

  private MvcTestResult delete(long sectionId) {
    return mvc.delete().uri("/v1/curations/%d".formatted(sectionId)).session(session()).exchange();
  }

  private static OffsetDateTime at(int hourOffset) {
    return BASE_TIME.plusHours(hourOffset);
  }

  private static MockHttpSession session() {
    return AdminSessionTestSupport.authenticatedSession(
        AdminSessionTestSupport.ACCOUNT_ID, Instant.now());
  }

  private JdbcClient core() {
    return JdbcClient.create(coreDataSource);
  }
}
