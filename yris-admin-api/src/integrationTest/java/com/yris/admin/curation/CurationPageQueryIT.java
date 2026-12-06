package com.yris.admin.curation;

import static org.assertj.core.api.Assertions.assertThat;

import com.yris.admin.DatabaseCleaner;
import com.yris.admin.curation.CurationFixtures.AnimeSpec;
import com.yris.admin.curation.CurationFixtures.SectionSpec;
import com.yris.admin.testsupport.AdminSessionTestSupport;
import com.yris.admin.testsupport.PostgresSpringBootTest;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

/**
 * 페이지 단일 모수 조회를 <strong>실제 core 스키마 위에서</strong> 돌린다.
 *
 * <p>서비스가 아니라 HTTP로 두드리는 것은 이 조회가 지는 약속에 <strong>응답의 모양</strong>이 포함되기 때문이다 — 화면은 이 한 응답으로 목록과 미리보기
 * 카드를 함께 그리므로, 필드 이름·중첩 형태·«없음»의 표현이 곧 계약이다.
 *
 * <p>에셋 주소를 이 소스셋에서만 주입한다. 배포 설정이 비어 있으면 커버 URL이 아예 서지 않으므로, 값이 있을 때 <strong>완성 주소가 나오는지</strong>를
 * 보려면 그 값이 있어야 한다.
 */
@PostgresSpringBootTest
@AutoConfigureMockMvc
@TestPropertySource(properties = "yris.asset.base-url=https://cdn.test")
class CurationPageQueryIT {

  private static final long ONE_PIECE_ID = 21L;
  private static final long BLEACH_ID = 22L;
  private static final long NAMELESS_ID = 23L;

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
  @DisplayName("정렬")
  class Ordering {

    /**
     * 목록의 세로 순서는 서버가 끝낸다.
     *
     * <p>게시분을 삽입 순서와 어긋나게 심는다 — 그래야 «게시 순서»가 실제로 읽히는지, 아니면 우연히 넣은 순서가 맞아떨어진 것인지가 갈린다.
     */
    @Test
    @DisplayName("게시 중이 게시 순서로 먼저, 보관이 최근 저장순으로 뒤에 선다")
    void ordersPublishedByReleaseOrderThenArchivedByRecentSave() {
      long alpha = insertSection("alpha", "알파", at(1));
      long bravo = insertSection("bravo", "브라보", at(2));
      long olderArchived = insertSection("charlie", "찰리", at(3));
      long newerArchived = insertSection("delta", "델타", at(4));
      CurationFixtures.publish(core(), alpha, 2);
      CurationFixtures.publish(core(), bravo, 1);

      assertThat(page(""))
          .hasStatusOk()
          .bodyJson()
          .satisfies(
              body -> {
                assertThat(body).extractingPath("$.sections.length()").isEqualTo(4);
                assertThat(body).extractingPath("$.sections[0].sectionId").isEqualTo((int) bravo);
                assertThat(body).extractingPath("$.sections[0].publishedOrder").isEqualTo(1);
                assertThat(body).extractingPath("$.sections[1].sectionId").isEqualTo((int) alpha);
                assertThat(body).extractingPath("$.sections[1].publishedOrder").isEqualTo(2);
                assertThat(body)
                    .extractingPath("$.sections[2].sectionId")
                    .isEqualTo((int) newerArchived);
                assertThat(body).extractingPath("$.sections[2].publishedOrder").isNull();
                assertThat(body)
                    .extractingPath("$.sections[3].sectionId")
                    .isEqualTo((int) olderArchived);
              });
    }

    /** 0건은 오류가 아니다 — 화면이 이 빈 배열로 «아직 만든 섹션이 없음»을 그린다. */
    @Test
    @DisplayName("섹션이 하나도 없으면 빈 목록으로 200이다")
    void answersWithEmptyListWhenNothingIsAuthored() {
      assertThat(page(""))
          .hasStatusOk()
          .bodyJson()
          .extractingPath("$.sections")
          .asArray()
          .isEmpty();
    }
  }

  @Nested
  @DisplayName("항목 작품 재료")
  class ItemMaterial {

    /**
     * 미리보기 카드가 필요로 하는 값이 항목마다 한 줄에 실린다.
     *
     * <p>표시명 폴백 세 칸을 한 섹션에 함께 둔다 — 한 칸만 있는 픽스처로는 «어느 칸이 쓰였는지»를 가릴 수 없다.
     */
    @Test
    @DisplayName("표시명 폴백·커버 주소·장르·총 회차·공개 여부가 항목마다 실린다")
    void carriesEveryPreviewFieldPerItem() {
      CurationFixtures.insertAnime(
          core(),
          ONE_PIECE_ID,
          new AnimeSpec("원피스", "ONE PIECE", "covers/one-piece.jpg", "adventure", 1100, true));
      CurationFixtures.insertAnime(
          core(),
          BLEACH_ID,
          new AnimeSpec(null, "BLEACH", "covers/bleach.jpg", "action", 366, false));
      CurationFixtures.insertAnime(
          core(), NAMELESS_ID, new AnimeSpec(null, null, "covers/nameless.jpg", null, null, true));
      long sectionId = insertSection("beginner-friendly", "입문용", at(1));
      CurationFixtures.insertItem(core(), sectionId, ONE_PIECE_ID, 1, "길지만 쉽다", "Long but easy");
      CurationFixtures.insertItem(core(), sectionId, BLEACH_ID, 2, null, null);
      CurationFixtures.insertItem(core(), sectionId, NAMELESS_ID, 3, null, null);

      assertThat(page(""))
          .hasStatusOk()
          .bodyJson()
          .satisfies(
              body -> {
                assertThat(body).extractingPath("$.sections[0].items.length()").isEqualTo(3);
                assertThat(body)
                    .extractingPath("$.sections[0].items[0].displayTitle")
                    .isEqualTo("원피스");
                assertThat(body)
                    .extractingPath("$.sections[0].items[0].coverUrl")
                    .isEqualTo("https://cdn.test/covers/one-piece.jpg");
                assertThat(body)
                    .extractingPath("$.sections[0].items[0].genreCode")
                    .isEqualTo("adventure");
                assertThat(body)
                    .extractingPath("$.sections[0].items[0].totalEpisodes")
                    .isEqualTo(1100);
                assertThat(body).extractingPath("$.sections[0].items[0].isOpened").isEqualTo(true);
                assertThat(body).extractingPath("$.sections[0].items[0].displayOrder").isEqualTo(1);
                assertThat(body)
                    .extractingPath("$.sections[0].items[0].recommendationReason.ko")
                    .isEqualTo("길지만 쉽다");
                assertThat(body)
                    .extractingPath("$.sections[0].items[0].recommendationReason.en")
                    .isEqualTo("Long but easy");
                assertThat(body)
                    .extractingPath("$.sections[0].items[1].displayTitle")
                    .as("한국어 제목이 없으면 영문으로 접힌다")
                    .isEqualTo("BLEACH");
                assertThat(body).extractingPath("$.sections[0].items[1].isOpened").isEqualTo(false);
                assertThat(body)
                    .extractingPath("$.sections[0].items[1].recommendationReason.ko")
                    .as("미저작 이유도 객체로 서고 두 언어만 비어 있다")
                    .isNull();
                assertThat(body)
                    .extractingPath("$.sections[0].items[2].displayTitle")
                    .as("두 언어가 모두 없으면 식별자가 표시명이다")
                    .isEqualTo(String.valueOf(NAMELESS_ID));
              });
    }

    /** 반쪽 주소를 내면 링크는 서는데 눌러도 닿지 않는다 — 키가 없으면 URL을 만들지 않는다. */
    @Test
    @DisplayName("커버 키가 없는 작품은 커버 주소도 비어 있다")
    void omitsCoverUrlWithoutStoredKey() {
      CurationFixtures.insertAnime(
          core(), ONE_PIECE_ID, new AnimeSpec("원피스", null, null, "adventure", 1100, true));
      long sectionId = insertSection("beginner-friendly", "입문용", at(1));
      CurationFixtures.insertItem(core(), sectionId, ONE_PIECE_ID, 1, null, null);

      assertThat(page(""))
          .hasStatusOk()
          .bodyJson()
          .satisfies(
              body -> {
                assertThat(body)
                    .extractingPath("$.sections[0].items[0].displayTitle")
                    .isEqualTo("원피스");
                assertThat(body).extractingPath("$.sections[0].items[0].coverUrl").isNull();
              });
    }
  }

  @Nested
  @DisplayName("거르기")
  class Filtering {

    @Test
    @DisplayName("게시 여부로 부분집합만 남긴다")
    void narrowsByPublishState() {
      long published = insertSection("alpha", "알파", at(1));
      insertSection("bravo", "브라보", at(2));
      CurationFixtures.publish(core(), published, 1);

      assertThat(page("?status=published"))
          .hasStatusOk()
          .bodyJson()
          .satisfies(
              body -> {
                assertThat(body).extractingPath("$.sections.length()").isEqualTo(1);
                assertThat(body).extractingPath("$.sections[0].slug").isEqualTo("alpha");
              });

      assertThat(page("?status=archived"))
          .hasStatusOk()
          .bodyJson()
          .satisfies(
              body -> {
                assertThat(body).extractingPath("$.sections.length()").isEqualTo(1);
                assertThat(body).extractingPath("$.sections[0].slug").isEqualTo("bravo");
              });
    }

    /** 어드민이 제목으로 찾든 슬러그로 찾든, 대문자로 치든 소문자로 치든 같은 것을 찾는다. */
    @Test
    @DisplayName("제목·슬러그 부분일치로 거르고 대소문자를 무시한다")
    void narrowsByTitleOrSlugFragment() {
      insertSection("beginner-friendly", "입문용 명작", at(1));
      insertSection("hidden-gems", "숨은 명작", at(2));
      insertSection("weekly-picks", "이번 주 추천", at(3));

      assertThat(page("?query=명작"))
          .hasStatusOk()
          .bodyJson()
          .extractingPath("$.sections.length()")
          .isEqualTo(2);
      assertThat(page("?query=BEGINNER"))
          .hasStatusOk()
          .bodyJson()
          .satisfies(
              body -> {
                assertThat(body).extractingPath("$.sections.length()").isEqualTo(1);
                assertThat(body)
                    .extractingPath("$.sections[0].slug")
                    .isEqualTo("beginner-friendly");
              });
    }

    /**
     * 검색 축은 제목(ko)·슬러그 둘뿐이다.
     *
     * <p>영문 제목까지 축에 들면 어드민이 한국어로 친 검색어가 영문만 걸린 섹션을 데려오고, 화면 목록에는 왜 걸렸는지 보이지 않는 행이 섞인다. 그래서 축이 넓어진
     * 것을 잡으려면 «영문만 맞는 섹션»이 빠지는 것을 직접 봐야 한다 — 걸러진 쪽이 하나도 없는 검사로는 축이 셋이 돼도 초록이다.
     */
    @Test
    @DisplayName("영문 제목만 맞는 섹션은 검색에서 빠진다")
    void ignoresEnglishTitleAsSearchAxis() {
      CurationFixtures.insertSection(
          core(), new SectionSpec("hidden-gems", "숨은 보석", "Weekly Picks", null, null, at(1)));
      insertSection("weekly-picks", "이번 주 추천", at(2));

      assertThat(page("?query=weekly"))
          .hasStatusOk()
          .bodyJson()
          .satisfies(
              body -> {
                assertThat(body).extractingPath("$.sections.length()").isEqualTo(1);
                assertThat(body)
                    .extractingPath("$.sections[0].slug")
                    .as("슬러그로 걸린 섹션만 남는다")
                    .isEqualTo("weekly-picks");
              });
    }
  }

  private long insertSection(String slug, String titleKo, OffsetDateTime updatedAt) {
    return CurationFixtures.insertSection(
        core(), new SectionSpec(slug, titleKo, null, null, null, updatedAt));
  }

  private MvcTestResult page(String queryString) {
    return mvc.get().uri("/v1/curations" + queryString).session(session()).exchange();
  }

  private static OffsetDateTime at(int hourOffset) {
    return BASE_TIME.plusHours(hourOffset);
  }

  /** 방금 발급된 세션 — 여기서 확인하려는 것은 만료 규칙이 아니라 조회 응답이다. */
  private static MockHttpSession session() {
    return AdminSessionTestSupport.authenticatedSession(
        AdminSessionTestSupport.ACCOUNT_ID, Instant.now());
  }

  private JdbcClient core() {
    return JdbcClient.create(coreDataSource);
  }
}
