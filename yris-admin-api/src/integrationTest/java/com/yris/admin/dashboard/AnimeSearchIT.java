package com.yris.admin.dashboard;

import static org.assertj.core.api.Assertions.assertThat;

import com.yris.admin.DatabaseCleaner;
import com.yris.admin.dashboard.dto.interdomain.query.AnimeSearchQuery;
import com.yris.admin.dashboard.dto.interdomain.result.AnimeSearchResult;
import com.yris.admin.dashboard.service.DashboardService;
import com.yris.admin.job.GuideGenJobFixtures;
import com.yris.admin.testsupport.PostgresSpringBootTest;
import java.util.List;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.TestPropertySource;

/**
 * 검색 자동완성을 <strong>실제 계약 뷰 위에서</strong> 돌린다.
 *
 * <p>다섯 축을 동시에 훑는 것이 이 조회의 성질이라, 축 하나만 있는 픽스처로는 «어느 축이 걸렸는지»를 가릴 수 없다. 그래서 제목 축과 식별자 축이 서로 다른 작품을
 * 가리키는 상태를 만들어 둔다.
 *
 * <p>공개 여부는 <strong>다른 논리 DB</strong>에서 온다. 그 절반이 빠진 상태(작품 축 행이 없는 등록)도 함께 두어, 응답이 있지도 않은 노출을 참으로
 * 말하지 않는지 본다.
 */
@PostgresSpringBootTest
@TestPropertySource(properties = "yris.asset.base-url=https://asset.test")
class AnimeSearchIT {

  private static final long SPY_FAMILY_ID = 23L;

  @Autowired private DashboardService dashboardService;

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

  @Nested
  @DisplayName("제목 축")
  class TitleAxes {

    @Test
    @DisplayName("영문 제목의 일부로 찾는다")
    void matchesEnglishTitleFragment() {
      insertSpyFamily();

      assertThat(animeIds(search("spy"))).containsExactly(SPY_FAMILY_ID);
    }

    @Test
    @DisplayName("한국어 제목의 일부로도 찾는다")
    void matchesKoreanTitleFragment() {
      insertSpyFamily();

      assertThat(animeIds(search("스파이"))).containsExactly(SPY_FAMILY_ID);
    }

    /** 어드민이 대문자로 치든 소문자로 치든 같은 것을 찾는다. */
    @Test
    @DisplayName("대소문자를 무시한다")
    void ignoresCase() {
      insertSpyFamily();

      assertThat(animeIds(search("SPY"))).isEqualTo(animeIds(search("spy")));
    }

    /** 로마자·원제 축도 함께 훑지 않으면 도달할 수 없는 작품이 생긴다. */
    @Test
    @DisplayName("로마자·원제 축도 훑는다")
    void matchesRomajiAndNativeAxes() {
      GuideGenJobFixtures.registerAnime(guideGen(), 1L);
      GuideGenJobFixtures.insertAnimeMeta(guideGen(), 1L, null, "ONE PIECE", null, null);
      GuideGenJobFixtures.registerAnime(guideGen(), 2L);
      GuideGenJobFixtures.insertAnimeMeta(guideGen(), 2L, null, null, null, "ワンピース");

      assertThat(animeIds(search("piece"))).containsExactly(1L);
      assertThat(animeIds(search("ワンピ"))).containsExactly(2L);
    }
  }

  @Nested
  @DisplayName("식별자 축")
  class IdentifierAxis {

    @Test
    @DisplayName("검색어 전체가 숫자면 식별자 정확 일치로도 찾는다")
    void matchesIdentifierExactly() {
      insertSpyFamily();
      DashboardFixtures.registerWithTitle(guideGen(), 2L, "alpha");
      DashboardFixtures.registerWithTitle(guideGen(), 21L, "bravo");

      assertThat(animeIds(search("23"))).containsExactly(SPY_FAMILY_ID);
    }

    /** 식별자는 사람이 읽는 이름이 아니라, 부분일치로 늘어난 목록은 찾던 것과 관계가 없다. */
    @Test
    @DisplayName("식별자 축은 부분일치하지 않는다")
    void doesNotMatchIdentifierPartially() {
      DashboardFixtures.registerWithTitle(guideGen(), 2L, "alpha");
      DashboardFixtures.registerWithTitle(guideGen(), 21L, "bravo");
      DashboardFixtures.registerWithTitle(guideGen(), 23L, "charlie");

      assertThat(animeIds(search("2"))).containsExactly(2L);
    }
  }

  @Nested
  @DisplayName("결과 형태")
  class ResultShape {

    /** 0건은 오류가 아니다 — 화면이 이 빈 배열로 「검색 결과 없음」을 그린다. */
    @Test
    @DisplayName("매치가 없으면 빈 목록이다")
    void answersWithEmptyList() {
      insertSpyFamily();

      assertThat(search("존재하지 않는 제목")).isEmpty();
    }

    @Test
    @DisplayName("매치가 상한을 넘으면 상한까지만 제안한다")
    void capsSuggestions() {
      for (int index = 0; index < 12; index++) {
        DashboardFixtures.registerWithTitle(guideGen(), index + 1L, "match-%02d".formatted(index));
      }

      assertThat(search("match")).hasSize(10);
    }

    /** 와일드카드로 찾는 사람은 그 문자열이 든 제목을 찾는 것이지 아무 제목이나 찾는 것이 아니다. */
    @Test
    @DisplayName("검색어의 와일드카드는 리터럴로 취급한다")
    void treatsWildcardsAsLiterals() {
      DashboardFixtures.registerWithTitle(guideGen(), 1L, "100% orange");
      DashboardFixtures.registerWithTitle(guideGen(), 2L, "100abc");

      assertThat(animeIds(search("100%"))).containsExactly(1L);
      assertThat(animeIds(search("100_bc"))).as("밑줄도 한 글자 대체가 아니다").isEmpty();
    }
  }

  @Nested
  @DisplayName("공개 여부")
  class Exposure {

    /** 큐레이션의 작품 추가 검색이 이 값으로 「메인 미노출」 배지를 그린다. */
    @Test
    @DisplayName("작품 축의 게시 상태가 그대로 실린다")
    void carriesPublishStatus() {
      DashboardFixtures.registerWithTitle(guideGen(), 1L, "match-open");
      DashboardFixtures.insertCoreAnime(core(), 1L, true);
      DashboardFixtures.registerWithTitle(guideGen(), 2L, "match-closed");
      DashboardFixtures.insertCoreAnime(core(), 2L, false);

      List<AnimeSearchResult.Item> items = search("match");

      assertThat(items).extracting(AnimeSearchResult.Item::animeId).containsExactly(2L, 1L);
      assertThat(byAnimeId(items, 1L).opened()).isTrue();
      assertThat(byAnimeId(items, 2L).opened()).isFalse();
    }

    /** 있지도 않은 노출을 참으로 말하면 사람이 확인하러 헛걸음한다. */
    @Test
    @DisplayName("작품 축 행이 없으면 공개가 아닌 것으로 본다")
    void treatsMissingAnimeRowAsClosed() {
      DashboardFixtures.registerWithTitle(guideGen(), 1L, "match-orphan");

      assertThat(search("match").getFirst().opened()).isFalse();
    }
  }

  @Nested
  @DisplayName("커버")
  class Cover {

    /** 큐레이션의 작품 추가가 고르는 순간 이 값으로 포스터를 그린다. */
    @Test
    @DisplayName("작품 축의 커버 키에 에셋 base를 붙여 싣고, 키나 작품 행이 없으면 null이다")
    void carriesCoverUrl() {
      DashboardFixtures.registerWithTitle(guideGen(), 1L, "match-cover");
      DashboardFixtures.insertCoreAnime(core(), 1L, true, "cover/1/cover.932f3c64d2627711.img");
      DashboardFixtures.registerWithTitle(guideGen(), 2L, "match-bare");
      DashboardFixtures.insertCoreAnime(core(), 2L, true);
      DashboardFixtures.registerWithTitle(guideGen(), 3L, "match-orphan");

      List<AnimeSearchResult.Item> items = search("match");

      assertThat(byAnimeId(items, 1L).coverUrl())
          .isEqualTo("https://asset.test/cover/1/cover.932f3c64d2627711.img");
      assertThat(byAnimeId(items, 2L).coverUrl()).isNull();
      assertThat(byAnimeId(items, 3L).coverUrl()).isNull();
    }
  }

  private void insertSpyFamily() {
    GuideGenJobFixtures.registerAnime(guideGen(), SPY_FAMILY_ID);
    GuideGenJobFixtures.insertAnimeMeta(
        guideGen(), SPY_FAMILY_ID, "스파이 패밀리", "SPY x FAMILY", "SPY x FAMILY", "SPY×FAMILY");
  }

  private List<AnimeSearchResult.Item> search(String text) {
    return dashboardService.search(new AnimeSearchQuery(text)).items();
  }

  private static List<Long> animeIds(List<AnimeSearchResult.Item> items) {
    return items.stream().map(AnimeSearchResult.Item::animeId).toList();
  }

  private static AnimeSearchResult.Item byAnimeId(
      List<AnimeSearchResult.Item> items, long animeId) {
    return items.stream().filter(item -> item.animeId() == animeId).findFirst().orElseThrow();
  }

  private JdbcClient guideGen() {
    return JdbcClient.create(guideGenDataSource);
  }

  private JdbcClient core() {
    return JdbcClient.create(coreDataSource);
  }
}
