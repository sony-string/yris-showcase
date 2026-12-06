package com.yris.admin.blocklayout;

import static org.assertj.core.api.Assertions.assertThat;

import com.yris.admin.DatabaseCleaner;
import com.yris.admin.common.security.AdminSession;
import com.yris.admin.dashboard.DashboardFixtures;
import com.yris.admin.testsupport.AdminAccountFixtures;
import com.yris.admin.testsupport.PostgresSpringBootTest;
import java.io.UnsupportedEncodingException;
import java.time.Instant;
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
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

/**
 * 노출 설정 계약이 <strong>진짜 요청 경로에서</strong> 어떤 응답이 되는가.
 *
 * <p>거절의 형태를 여기서 보는 이유는 그것이 계층 하나의 성질이 아니기 때문이다. 검증은 service가 하고 응답 조립은 어드바이스가 하며, 그사이에 프레임워크가 만드는
 * 4xx가 끼어들 수 있다 — 셋이 함께 도는 자리에서만 「화면이 사유를 고를 수 있는가」가 확인된다.
 *
 * <p>세션 발급 시각을 지금으로 두어 심는다. 인증 인터셉터가 발급 시각 + 수명으로 만료를 판정하므로, 고정 시각을 쓰면 시간이 지나면서 조용히 401이 된다.
 */
@PostgresSpringBootTest
@AutoConfigureMockMvc
class BlockLayoutApiIT {

  private static final String INVALID_REQUEST = "invalid-request";

  @Autowired private MockMvcTester mvc;

  @Autowired
  @Qualifier("coreDataSource")
  private DataSource coreDataSource;

  @Autowired
  @Qualifier("guideGenDataSource")
  private DataSource guideGenDataSource;

  private long animeId;

  @BeforeEach
  void insertAnime() {
    animeId = BlockLayoutFixtures.insertAnime(core());
  }

  @AfterEach
  void clearFixtures() {
    new DatabaseCleaner(new JdbcTemplate(coreDataSource)).clear();
    DashboardFixtures.clear(guideGen());
  }

  @Nested
  @DisplayName("조회 응답의 형태")
  class ReadShape {

    /** 케이스 1·2·5·9 — 나가고 있는 구성 한 벌이 열 줄로 온다. */
    @Test
    @DisplayName("구성이 없는 작품은 10행과 빈 반영 시각으로 답한다")
    void neverPublishedAnime() {
      MvcTestResult result = get("/v1/anime/%d/block-layout".formatted(animeId));

      assertThat(result).hasStatusOk();
      assertThat(result).bodyJson().extractingPath("$.publishedAt").isNull();
      assertThat(result)
          .bodyJson()
          .extractingPath("$.blocks.length()")
          .as("고르지 않은 블록도 자기 줄을 가진다")
          .isEqualTo(10);
      assertThat(result)
          .bodyJson()
          .extractingPath("$.blocks[0].blockType")
          .isEqualTo("episode-summary");
      assertThat(result).bodyJson().extractingPath("$.blocks[0].generated").isEqualTo(false);
      assertThat(result).bodyJson().extractingPath("$.blocks[0].selected").isEqualTo(false);
      assertThat(result).bodyJson().extractingPath("$.blocks[0].displayOrder").isNull();
    }

    /** 케이스 8 — 구성은 언어와 무관하므로 언어를 실을 자리가 없다. */
    @Test
    @DisplayName("언어 파라미터는 응답을 바꾸지 않는다 — 계약에 없는 값이다")
    void ignoresLanguageParameter() {
      String withoutLang = body(get("/v1/anime/%d/block-layout".formatted(animeId)));
      String withLang = body(get("/v1/anime/%d/block-layout?lang=en".formatted(animeId)));

      assertThat(withLang).isEqualTo(withoutLang);
    }

    /** 케이스 22 — 상속 중이면 작품 기본 구성이 실려 온다. */
    @Test
    @DisplayName("상속 중인 회차는 inherited가 참이다")
    void inheritedEpisode() {
      long episodeId = insertEpisode();

      assertThat(get("/v1/anime/%d/episodes/%d/block-layout".formatted(animeId, episodeId)))
          .hasStatusOk()
          .bodyJson()
          .extractingPath("$.inherited")
          .isEqualTo(true);
    }
  }

  @Nested
  @DisplayName("반영 요청 거절")
  class PublishRejections {

    /** 케이스 16 — 스키마에 값 검사가 없어 이 판정이 어휘를 지키는 전부다. */
    @Test
    @DisplayName("표준 10종 밖 블록 종류는 400 invalid-request다")
    void rejectsUnknownBlockType() {
      assertThat(
              publishAnime(
                  """
          {"items": [{"blockType": "unknown-block", "displayOrder": 1}]}
          """))
          .hasStatus(HttpStatus.BAD_REQUEST)
          .bodyJson()
          .extractingPath("$.type")
          .isEqualTo(INVALID_REQUEST);
    }

    /** 케이스 14. */
    @Test
    @DisplayName("자리 번호에 빠진 값이 있으면 400 invalid-request다")
    void rejectsGapsInDisplayOrder() {
      assertThat(
              publishAnime(
                  """
                  {"items": [{"blockType": "clue-board", "displayOrder": 1},
                             {"blockType": "timeline", "displayOrder": 3},
                             {"blockType": "world-memo", "displayOrder": 7}]}
                  """))
          .hasStatus(HttpStatus.BAD_REQUEST)
          .bodyJson()
          .extractingPath("$.type")
          .isEqualTo(INVALID_REQUEST);
    }

    /** 케이스 15. */
    @Test
    @DisplayName("자리 번호가 겹치면 400 invalid-request다")
    void rejectsDuplicateDisplayOrder() {
      assertThat(
              publishAnime(
                  """
                  {"items": [{"blockType": "clue-board", "displayOrder": 1},
                             {"blockType": "timeline", "displayOrder": 1},
                             {"blockType": "world-memo", "displayOrder": 2}]}
                  """))
          .hasStatus(HttpStatus.BAD_REQUEST)
          .bodyJson()
          .extractingPath("$.type")
          .isEqualTo(INVALID_REQUEST);
    }

    /** 케이스 17. */
    @Test
    @DisplayName("같은 블록 종류가 두 번이면 400 invalid-request다")
    void rejectsDuplicateBlockType() {
      assertThat(
              publishAnime(
                  """
                  {"items": [{"blockType": "clue-board", "displayOrder": 1},
                             {"blockType": "clue-board", "displayOrder": 2}]}
                  """))
          .hasStatus(HttpStatus.BAD_REQUEST)
          .bodyJson()
          .extractingPath("$.type")
          .isEqualTo(INVALID_REQUEST);
    }

    @Test
    @DisplayName("항목 배열이 없으면 400 invalid-request다 — 빈 배열과 다르다")
    void rejectsMissingItems() {
      assertThat(publishAnime("{}"))
          .hasStatus(HttpStatus.BAD_REQUEST)
          .bodyJson()
          .extractingPath("$.type")
          .isEqualTo(INVALID_REQUEST);
      assertThat(
              publishAnime(
                  """
          {"items": []}
          """))
          .as("빈 배열은 「아무 블록도 세우지 않는다」이고 오류가 아니다")
          .hasStatusOk();
    }

    /** 케이스 18 — 거부된 블록 종류가 확장 필드로 실린다. */
    @Test
    @DisplayName("미생성 블록은 409 block-not-generated이고 그 종류를 실어 보낸다")
    void rejectsUngeneratedBlocks() {
      DashboardFixtures.insertReviewView(
          guideGen(), animeId, 1, "ko", "clue-board", DashboardFixtures.APPROVED);

      assertThat(
              publishAnime(
                  """
                  {"items": [{"blockType": "clue-board", "displayOrder": 1},
                             {"blockType": "world-memo", "displayOrder": 2}]}
                  """))
          .hasStatus(HttpStatus.CONFLICT)
          .bodyJson()
          .isLenientlyEqualTo(
              """
              {"type": "block-not-generated", "status": 409, "blockTypes": ["world-memo"]}
              """);
    }
  }

  @Nested
  @DisplayName("없는 대상")
  class MissingTargets {

    /** 케이스 29. */
    @Test
    @DisplayName("없는 작품은 404 anime-not-found다")
    void missingAnime() {
      assertThat(get("/v1/anime/999999/block-layout"))
          .hasStatus(HttpStatus.NOT_FOUND)
          .bodyJson()
          .extractingPath("$.type")
          .isEqualTo("anime-not-found");
    }

    /** 케이스 30 — 소속이 어긋나는 것과 아예 없는 것을 구분해 답하지 않는다. */
    @Test
    @DisplayName("남의 작품의 회차는 404 episode-not-found다")
    void episodeOfAnotherAnime() {
      long otherAnimeId = BlockLayoutFixtures.insertAnime(core());
      long episodeId = insertEpisode();

      assertThat(get("/v1/anime/%d/episodes/%d/block-layout".formatted(otherAnimeId, episodeId)))
          .hasStatus(HttpStatus.NOT_FOUND)
          .bodyJson()
          .extractingPath("$.type")
          .isEqualTo("episode-not-found");
    }
  }

  /** 케이스 26·27 — 상속 복귀는 멱등이고, 지울 것이 없어도 200이다. */
  @Test
  @DisplayName("상속 복귀는 두 번 눌러도 200이다")
  void revertIsIdempotent() {
    long episodeId = insertEpisode();

    assertThat(delete(episodeId)).hasStatusOk();
    assertThat(delete(episodeId)).hasStatusOk();
  }

  private long insertEpisode() {
    long seasonId = BlockLayoutFixtures.insertSeason(core(), animeId, 1);
    return BlockLayoutFixtures.insertEpisode(core(), animeId, seasonId, 1, 1, "첫 회");
  }

  private MvcTestResult get(String uri) {
    return mvc.get().uri(uri).session(session()).exchange();
  }

  private MvcTestResult publishAnime(String body) {
    return mvc.post()
        .uri("/v1/anime/%d/block-layout/publish".formatted(animeId))
        .contentType(MediaType.APPLICATION_JSON)
        .content(body)
        .session(session())
        .exchange();
  }

  private MvcTestResult delete(long episodeId) {
    return mvc.delete()
        .uri("/v1/anime/%d/episodes/%d/block-layout".formatted(animeId, episodeId))
        .session(session())
        .exchange();
  }

  private static String body(MvcTestResult result) {
    try {
      return result.getResponse().getContentAsString();
    } catch (UnsupportedEncodingException e) {
      throw new IllegalStateException("응답 본문을 읽지 못했다", e);
    }
  }

  private JdbcClient core() {
    return JdbcClient.create(coreDataSource);
  }

  private JdbcClient guideGen() {
    return JdbcClient.create(guideGenDataSource);
  }

  /** 유효한 세션 — 속성 이름을 프로덕션 상수에서 가져오므로 이름이 바뀌면 컴파일이 깨진다. */
  private static MockHttpSession session() {
    MockHttpSession session = new MockHttpSession();
    session.setAttribute(AdminSession.ACCOUNT_ID, AdminAccountFixtures.KYP.id());
    session.setAttribute(AdminSession.ISSUED_AT, Instant.now());
    return session;
  }
}
