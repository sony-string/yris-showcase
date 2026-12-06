package com.yris.admin.anime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.yris.admin.DatabaseCleaner;
import com.yris.admin.anime.dto.interdomain.query.AnimeManageListQuery;
import com.yris.admin.anime.dto.interdomain.result.AnimeManagePageResult;
import com.yris.admin.anime.exception.AnimeException;
import com.yris.admin.anime.service.AnimeManageListService;
import com.yris.admin.common.exception.ErrorCode;
import com.yris.admin.crossdb.guidegen.repository.ContractViewSql;
import com.yris.admin.dashboard.DashboardFixtures;
import com.yris.admin.job.GuideGenJobFixtures;
import com.yris.admin.testsupport.PostgresSpringBootTest;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.LongStream;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * 작품 관리 목록을 <strong>두 논리 DB 위에서</strong> 돌린다(SPEC-FDH-135-list-api §4).
 *
 * <p>모수는 core 작품 행이고 이름·등록 상태는 계약 뷰에서 온다 — 한쪽만 있는 상태(작품 행만 있는 미완성 등록)가 이 조회의 존재 이유라 목으로는 만들 수 없다.
 */
@PostgresSpringBootTest
class AnimeManageListIT {

  @Autowired private AnimeManageListService animeManageListService;

  @Autowired
  @Qualifier("guideGenDataSource")
  private DataSource guideGenDataSource;

  @Autowired
  @Qualifier("coreDataSource")
  private DataSource coreDataSource;

  @BeforeEach
  @AfterEach
  void clearFixtures() {
    DashboardFixtures.clear(guideGen());
    new DatabaseCleaner(new JdbcTemplate(coreDataSource)).clear();
  }

  @Test
  @DisplayName("첫 묶음은 식별자 내림차순 20개이고, 커서로 이으면 남은 것만 겹침 없이 온다 — 사이에 등록돼도 밀리지 않는다")
  void pagesByIdentifierCursor() {
    LongStream.rangeClosed(1, 25).forEach(this::registerAnime);

    AnimeManagePageResult first = page(null, null, null);
    assertThat(ids(first))
        .containsExactlyElementsOf(LongStream.iterate(25, id -> id - 1).limit(20).boxed().toList());
    assertThat(first.nextCursor()).isEqualTo(6L);

    registerAnime(26);

    AnimeManagePageResult second = page(String.valueOf(first.nextCursor()), null, null);
    assertThat(ids(second)).containsExactly(5L, 4L, 3L, 2L, 1L);
    assertThat(second.nextCursor()).isNull();
  }

  @Test
  @DisplayName("등록 설정이 없는 작품도 나오고, 사유는 registration_missing · 표시명은 식별자다")
  void listsAnimeWithoutRegistration() {
    DashboardFixtures.insertCoreAnime(core(), 11, false);

    assertThat(page(null, null, null).items())
        .containsExactly(
            new AnimeManagePageResult.Item(11, "11", List.of("registration_missing"), false));
  }

  @Test
  @DisplayName("결손 사유는 위키 진입점 → 블록 선택 순서로 실리고, 철회는 플래그로 실린다")
  void carriesReasonsAndWithdrawal() {
    DashboardFixtures.insertCoreAnime(core(), 12, false);
    GuideGenJobFixtures.registerIncompleteAnime(guideGen(), 12);
    GuideGenJobFixtures.insertAnimeMeta(guideGen(), 12, "장송의 프리렌", null, null, null);
    DashboardFixtures.insertCoreAnime(core(), 13, false);
    GuideGenJobFixtures.registerWithdrawnAnime(guideGen(), 13);

    assertThat(page(null, null, null).items())
        .containsExactly(
            new AnimeManagePageResult.Item(13, "13", List.of(), true),
            new AnimeManagePageResult.Item(
                12, "장송의 프리렌", List.of("wiki_entrypoint_missing", "block_selection_empty"), false));
  }

  @Test
  @DisplayName("검색은 제목 부분일치와 식별자 일치를 모으고, 와일드카드는 리터럴이며, 없으면 빈 묶음이다")
  void searchesTitlesAndIdentifier() {
    registerAnime(12, "장송의 프리렌");
    registerAnime(21, "원피스");
    registerAnime(30, "100% 사랑");
    registerAnime(31, "1000 사랑");
    DashboardFixtures.insertCoreAnime(core(), 40, false);

    assertThat(ids(page(null, null, "프리렌"))).containsExactly(12L);
    assertThat(ids(page(null, null, "12"))).containsExactly(12L);
    assertThat(ids(page(null, null, "40"))).as("메타가 없는 미완성 등록도 식별자로 찾는다").containsExactly(40L);
    assertThat(ids(page(null, null, "100%"))).containsExactly(30L);
    assertThat(ids(page(null, null, " 사랑 "))).containsExactly(31L, 30L);

    AnimeManagePageResult none = page(null, null, "없는작품");
    assertThat(none.items()).isEmpty();
    assertThat(none.nextCursor()).isNull();
  }

  @Test
  @DisplayName("검색 결과도 같은 커서로 이어 내린다")
  void pagesSearchResults() {
    registerAnime(30, "사랑 1");
    registerAnime(31, "사랑 2");
    registerAnime(32, "사랑 3");

    AnimeManagePageResult first = page(null, "2", "사랑");
    assertThat(ids(first)).containsExactly(32L, 31L);
    assertThat(ids(page(String.valueOf(first.nextCursor()), "2", "사랑"))).containsExactly(30L);
  }

  /**
   * 맞는 작품이 바인드 상한(65,535)보다 많아도 검색이 선다 — 두 DB 사이에는 한 묶음 후보만 오간다(케이스 9a).
   *
   * <p>맞는 식별자를 전부 core로 넘기던 구현은 여기서 500으로 끝났다(작품 10만 개 실측).
   */
  @Test
  @DisplayName("제목이 맞는 작품이 7만 개여도 한 묶음씩 이어 내린다")
  void searchesBeyondBindParameterLimit() {
    int count = 70_000;
    core()
        .sql(
            """
            INSERT INTO translation (ko_text, en_text) SELECT NULL, NULL FROM generate_series(1, :n)
            """)
        .param("n", count)
        .update();
    core()
        .sql(
            """
            INSERT INTO anime (id, title_translation_id, publish_status)
            SELECT 100 + row_number() OVER (ORDER BY id), id, 'closed' FROM translation
            """)
        .update();
    guideGen()
        .sql(
            """
            INSERT INTO anime_meta (anime_id, title_ko, title_ko_provenance)
            SELECT g, '사랑 ' || g, 'collected' FROM generate_series(101, 100 + :n) g
            """)
        .param("n", count)
        .update();

    AnimeManagePageResult first = page(null, "50", "사랑");
    AnimeManagePageResult second = page(String.valueOf(first.nextCursor()), "50", "사랑");

    long top = 100L + count;
    assertThat(ids(first))
        .containsExactlyElementsOf(
            LongStream.iterate(top, id -> id - 1).limit(50).boxed().toList());
    assertThat(ids(second))
        .containsExactlyElementsOf(
            LongStream.iterate(top - 50, id -> id - 1).limit(50).boxed().toList());
  }

  @Test
  @DisplayName("작품 레코드가 없는 제목 일치는 빠지고, 나머지는 빠짐없이 이어 내린다")
  void skipsMatchesWithoutAnimeRecord() {
    registerAnime(30, "사랑 30");
    registerAnime(33, "사랑 33");
    GuideGenJobFixtures.insertAnimeMeta(guideGen(), 31, "사랑 31", null, null, null);
    GuideGenJobFixtures.insertAnimeMeta(guideGen(), 32, "사랑 32", null, null, null);

    assertThat(searchAll("사랑", 2)).containsExactly(33L, 30L);
  }

  /** 제목 후보가 꽉 찬 묶음에서는 경계 아래 식별자 일치를 미룬다 — 넣으면 그 사이 제목 일치를 건너뛴다. */
  @Test
  @DisplayName("식별자 일치가 아직 읽지 않은 제목 일치보다 작으면 다음 묶음으로 미룬다")
  void defersIdentifierMatchBelowBoundary() {
    registerAnime(30, "사랑 5");
    registerAnime(31, "사랑 5");
    registerAnime(32, "사랑 5");
    DashboardFixtures.insertCoreAnime(core(), 5, false);

    assertThat(searchAll("5", 2)).containsExactly(32L, 31L, 30L, 5L);
  }

  @ParameterizedTest
  @CsvSource(
      nullValues = "NULL",
      value = {
        "abc,NULL,NULL",
        "0,NULL,NULL",
        "NULL,0,NULL",
        "NULL,51,NULL",
        "NULL,x,NULL",
        "NULL,NULL,'  '"
      })
  @DisplayName("파라미터 위반은 전부 invalid-query")
  void rejectsInvalidParameters(String cursor, String size, String query) {
    assertThatThrownBy(() -> page(cursor, size, query))
        .isInstanceOf(AnimeException.class)
        .extracting(exception -> ((AnimeException) exception).getErrorCode())
        .isEqualTo(ErrorCode.INVALID_QUERY);
  }

  @Test
  @DisplayName("메타 뷰 조인에 식별자 묶음 조건이 붙는다 — 메타를 식별자 없이 조인해 자르지 않는다")
  void narrowsMetaJoinByIdentifiers() {
    assertThat(ContractViewSql.ANIME_MANAGE_FACTS_SELECT)
        .contains("AND m.anime_id IN (:animeIds)")
        .contains("WHERE r.anime_id IN (:animeIds)");
  }

  private void registerAnime(long animeId) {
    registerAnime(animeId, "작품 " + animeId);
  }

  private void registerAnime(long animeId, String titleKo) {
    DashboardFixtures.insertCoreAnime(core(), animeId, false);
    GuideGenJobFixtures.registerAnime(guideGen(), animeId);
    GuideGenJobFixtures.insertAnimeMeta(guideGen(), animeId, titleKo, null, null, null);
  }

  private AnimeManagePageResult page(String cursor, String size, String query) {
    return animeManageListService.page(new AnimeManageListQuery(cursor, size, query));
  }

  /** 검색을 끝까지 이어 내려 모은 식별자 — 커서를 따라가며 겹친 것이 있으면 그대로 드러난다. */
  private List<Long> searchAll(String query, int size) {
    List<Long> all = new ArrayList<>();
    String cursor = null;
    do {
      AnimeManagePageResult page = page(cursor, String.valueOf(size), query);
      all.addAll(ids(page));
      cursor = page.nextCursor() == null ? null : String.valueOf(page.nextCursor());
    } while (cursor != null);
    return all;
  }

  private static List<Long> ids(AnimeManagePageResult page) {
    return page.items().stream().map(AnimeManagePageResult.Item::animeId).toList();
  }

  private JdbcClient guideGen() {
    return JdbcClient.create(guideGenDataSource);
  }

  private JdbcClient core() {
    return JdbcClient.create(coreDataSource);
  }
}
