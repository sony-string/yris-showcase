package com.yris.admin.blocklayout;

import static org.assertj.core.api.Assertions.assertThat;

import com.yris.admin.DatabaseCleaner;
import com.yris.admin.blocklayout.dto.api.external.response.AdminEpisodeRowResponse;
import com.yris.admin.blocklayout.dto.interdomain.command.PublishBlockLayoutCommand;
import com.yris.admin.blocklayout.dto.interdomain.query.AdminEpisodeListQuery;
import com.yris.admin.blocklayout.dto.interdomain.result.AdminEpisodePageResult;
import com.yris.admin.blocklayout.service.BlockLayoutReadService;
import com.yris.admin.blocklayout.service.BlockLayoutService;
import com.yris.admin.common.security.AdminSession;
import com.yris.admin.testsupport.AdminAccountFixtures;
import com.yris.admin.testsupport.PostgresSpringBootTest;
import java.lang.reflect.RecordComponent;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

/**
 * 어드민 회차 목록 — 노출 설정 화면의 회차 선택기가 서 있는 자리.
 *
 * <p>천 회차 규모를 실제로 세우는 것이 이 테스트의 값이다. 페이지 창·전체 건수·번호 점프가 전부 데이터베이스의 창 자르기에 얹혀 있어, 규모가 없으면 「첫 페이지만
 * 맞는」 구현도 초록이 된다.
 */
@PostgresSpringBootTest
@AutoConfigureMockMvc
class AdminEpisodeListIT {

  private static final int SEASONS = 10;
  private static final int EPISODES_PER_SEASON = 100;

  @Autowired private BlockLayoutReadService readService;
  @Autowired private BlockLayoutService blockLayoutService;
  @Autowired private MockMvcTester mvc;

  @Autowired
  @Qualifier("coreDataSource")
  private DataSource coreDataSource;

  @AfterEach
  void clearFixtures() {
    new DatabaseCleaner(new JdbcTemplate(coreDataSource)).clear();
  }

  @Nested
  @DisplayName("천 회차 작품")
  class LargeAnime {

    /** 케이스 31. */
    @Test
    @DisplayName("한 페이지에 요청한 만큼만 오고 전체 건수가 함께 온다")
    void servesOnePageWithTotalCount() {
      long animeId = insertThousandEpisodeAnime();

      AdminEpisodePageResult result = list(animeId, "1", "100", null, null);

      assertThat(result.items()).hasSize(100);
      assertThat(result.totalCount()).isEqualTo(1000);
      assertThat(absoluteNumbers(result)).startsWith(1, 2, 3).endsWith(100);
    }

    /** 통산 번호 오름차순이 목록의 정렬 축이다 — 시즌 경계를 넘어도 이어진다. */
    @Test
    @DisplayName("통산 번호 오름차순이고 시즌 경계에서 끊기지 않는다")
    void ordersByAbsoluteNumberAcrossSeasons() {
      long animeId = insertThousandEpisodeAnime();

      AdminEpisodePageResult result = list(animeId, "2", "100", null, null);

      assertThat(absoluteNumbers(result)).startsWith(101).endsWith(200);
      assertThat(result.items().getFirst().seasonNumber()).isEqualTo(2);
      assertThat(result.items().getFirst().episodeNumber()).isEqualTo(1);
    }

    /**
     * 케이스 32 — 번호 점프는 「그 회차로 가라」이지 「그 페이지로 가라」가 아니다.
     *
     * <p><strong>내려가는 페이지 번호가 8인 것은 이 레포가 페이지를 1부터 세기 때문이다.</strong> 742화 앞에 741행이 있고 페이지 크기가 100이라
     * 창은 701~800이며, 그 창이 첫 페이지에서 여덟 번째다.
     */
    @Test
    @DisplayName("통산 번호로 점프하면 그 회차가 든 페이지가 오고 페이지 번호는 무시된다")
    void jumpsToThePageHoldingTheEpisode() {
      long animeId = insertThousandEpisodeAnime();

      AdminEpisodePageResult result = list(animeId, "1", "100", null, "742");

      assertThat(result.page()).isEqualTo(8);
      assertThat(absoluteNumbers(result)).startsWith(701).contains(742).endsWith(800);
    }

    /** 없는 번호는 형식 위반이 아니다 — 빈 목록과 실제 전체 건수로 답한다. */
    @Test
    @DisplayName("그 작품에 없는 통산 번호는 빈 목록과 전체 건수로 답한다")
    void unknownAbsoluteNumberYieldsEmptyFirstPage() {
      long animeId = insertThousandEpisodeAnime();

      AdminEpisodePageResult result = list(animeId, "3", "100", null, "9999");

      assertThat(result.items()).isEmpty();
      assertThat(result.page()).isEqualTo(1);
      assertThat(result.totalCount()).isEqualTo(1000);
    }

    /** 케이스 33 — 번호는 통산 번호 그대로다. 시즌 안에서 다시 1부터 세지 않는다. */
    @Test
    @DisplayName("시즌 필터는 그 시즌만 남기고 번호는 통산 번호 그대로다")
    void filtersBySeason() {
      long animeId = insertThousandEpisodeAnime();

      AdminEpisodePageResult result = list(animeId, "1", "100", "4", null);

      assertThat(result.totalCount()).isEqualTo(100);
      assertThat(absoluteNumbers(result)).startsWith(301).endsWith(400);
      assertThat(result.items()).allSatisfy(row -> assertThat(row.seasonNumber()).isEqualTo(4));
    }

    /** 시즌 필터 안에서의 점프도 같은 모수를 본다 — 한쪽에만 필터가 걸리면 페이지가 어긋난다. */
    @Test
    @DisplayName("시즌 필터 안에서 점프하면 그 시즌 기준으로 페이지를 고른다")
    void jumpsWithinTheFilteredSeason() {
      long animeId = insertThousandEpisodeAnime();

      AdminEpisodePageResult result = list(animeId, "1", "10", "4", "342");

      assertThat(result.page()).isEqualTo(5);
      assertThat(absoluteNumbers(result)).startsWith(341).endsWith(350);
      assertThat(result.totalCount()).isEqualTo(100);
    }
  }

  @Nested
  @DisplayName("작은 작품")
  class SmallAnime {

    /** 케이스 36 — 범위 밖 페이지는 거절이 아니다. */
    @Test
    @DisplayName("범위를 넘는 페이지는 빈 목록과 전체 건수로 답한다")
    void outOfRangePageIsNotAnError() {
      long animeId = insertSmallAnime();

      AdminEpisodePageResult result = list(animeId, "99", "100", null, null);

      assertThat(result.items()).isEmpty();
      assertThat(result.totalCount()).isEqualTo(10);
    }

    /** 케이스 34 — 그 회차만의 구성이 지금 사용자에게 나가고 있는가. */
    @Test
    @DisplayName("구성 행이 있는 회차만 직접 설정으로 표시된다")
    void marksOverriddenEpisodes() {
      long animeId = insertSmallAnime();
      long episodeId = list(animeId, null, null, null, null).items().get(2).episodeId();
      blockLayoutService.publishEpisodeBlockLayout(
          animeId, episodeId, new PublishBlockLayoutCommand(List.of()));

      AdminEpisodePageResult result = list(animeId, null, null, null, null);

      assertThat(result.items())
          .filteredOn(AdminEpisodePageResult.Row::overridden)
          .extracting(AdminEpisodePageResult.Row::episodeId)
          .as("항목이 0개여도 구성 행이 있으면 직접 설정이다")
          .containsExactly(episodeId);
    }

    @Test
    @DisplayName("소스가 제목을 주지 않은 회차는 제목이 비어 온다")
    void titleIsNullWhenTheSourceGaveNone() {
      long animeId = BlockLayoutFixtures.insertAnime(core());
      long seasonId = BlockLayoutFixtures.insertSeason(core(), animeId, 1);
      BlockLayoutFixtures.insertEpisode(core(), animeId, seasonId, 1, 1, "결전");
      BlockLayoutFixtures.insertEpisode(core(), animeId, seasonId, 2, 2, null);

      assertThat(list(animeId, null, null, null, null).items())
          .extracting(AdminEpisodePageResult.Row::title)
          .containsExactly("결전", null);
    }
  }

  /**
   * 케이스 35 — 서버는 화면의 편집분을 모른다.
   *
   * <p>필드 목록을 손으로 적는 것이 이 테스트의 값이다. 「어드민이 손대 뒀다」에 해당하는 값이 하나라도 생기면, 서버가 알 수 없는 사실을 계약이 약속하는 셈이 된다 —
   * 그 표시는 화면이 자기 편집 상태를 이 목록 위에 덧칠해서 만든다.
   *
   * <p>목록 자체는 <strong>자랄 수 있다</strong>. 작품 게시(FDH-183)가 회차 노출 상태를 가산했고, 그것은 서버가 실제로 아는 사실이라 이 규율에
   * 걸리지 않는다 — 여기서 막는 것은 «서버가 모르는 사실»이지 필드 수가 아니다. 그래서 앞 여섯 칸의 이름·순서를 그대로 요구하되(기존 소비자가 깨지지 않는 조건),
   * 뒤에 붙는 칸은 목록으로 나열해 <strong>무엇이 늘었는지 눈에 보이게</strong> 둔다.
   */
  @Test
  @DisplayName("목록 한 줄에 미반영 여부에 해당하는 값이 없다")
  void rowCarriesNoUnpublishedFlag() {
    assertThat(
            Arrays.stream(AdminEpisodeRowResponse.class.getRecordComponents())
                .map(RecordComponent::getName)
                .toList())
        .as("앞 여섯 칸은 이름·순서가 불변이고, 뒤에 붙은 것은 서버가 아는 사실뿐이어야 한다")
        .containsExactly(
            "episodeId",
            "absoluteNumber",
            "seasonNumber",
            "episodeNumber",
            "title",
            "overridden",
            "publishStatus");
  }

  /** 응답 봉투는 어드민 목록 공용 형태다 — 목록마다 다른 형태를 화면이 읽게 하지 않는다. */
  @Test
  @DisplayName("생략하면 첫 페이지·기본 크기 100으로 답한다")
  void appliesDefaults() {
    long animeId = insertSmallAnime();

    MvcTestResult result =
        mvc.get().uri("/v1/anime/%d/episodes".formatted(animeId)).session(session()).exchange();

    assertThat(result).hasStatusOk();
    assertThat(result).bodyJson().extractingPath("$.page").isEqualTo(1);
    assertThat(result).bodyJson().extractingPath("$.size").isEqualTo(100);
    assertThat(result).bodyJson().extractingPath("$.totalCount").isEqualTo(10);
    assertThat(result).bodyJson().extractingPath("$.items.length()").isEqualTo(10);
  }

  /** 시즌 10개 × 100회차 — 통산 번호가 시즌 경계를 넘어 이어진다. */
  private long insertThousandEpisodeAnime() {
    long animeId = BlockLayoutFixtures.insertAnime(core());
    for (int seasonNumber = 1; seasonNumber <= SEASONS; seasonNumber++) {
      long seasonId = BlockLayoutFixtures.insertSeason(core(), animeId, seasonNumber);
      BlockLayoutFixtures.insertEpisodes(
          core(),
          animeId,
          seasonId,
          (seasonNumber - 1) * EPISODES_PER_SEASON + 1,
          EPISODES_PER_SEASON);
    }
    return animeId;
  }

  private long insertSmallAnime() {
    long animeId = BlockLayoutFixtures.insertAnime(core());
    long seasonId = BlockLayoutFixtures.insertSeason(core(), animeId, 1);
    BlockLayoutFixtures.insertEpisodes(core(), animeId, seasonId, 1, 10);
    return animeId;
  }

  private AdminEpisodePageResult list(
      long animeId, String page, String size, String season, String startAbsolute) {
    return readService.listEpisodes(
        animeId, new AdminEpisodeListQuery(page, size, season, startAbsolute));
  }

  private static List<Integer> absoluteNumbers(AdminEpisodePageResult result) {
    return result.items().stream().map(AdminEpisodePageResult.Row::absoluteNumber).toList();
  }

  private JdbcClient core() {
    return JdbcClient.create(coreDataSource);
  }

  private static MockHttpSession session() {
    MockHttpSession session = new MockHttpSession();
    session.setAttribute(AdminSession.ACCOUNT_ID, AdminAccountFixtures.KYP.id());
    session.setAttribute(AdminSession.ISSUED_AT, Instant.now());
    return session;
  }
}
