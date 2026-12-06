package com.yris.admin.blocklayout;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.yris.admin.DatabaseCleaner;
import com.yris.admin.blocklayout.dto.interdomain.command.PublishBlockLayoutCommand;
import com.yris.admin.blocklayout.dto.interdomain.result.BlockLayoutResult;
import com.yris.admin.blocklayout.dto.interdomain.result.EpisodeBlockLayoutResult;
import com.yris.admin.blocklayout.service.BlockLayoutReadService;
import com.yris.admin.blocklayout.service.BlockLayoutService;
import com.yris.admin.dashboard.DashboardFixtures;
import com.yris.admin.testsupport.PostgresSpringBootTest;
import java.util.ArrayList;
import java.util.Comparator;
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

/**
 * 노출 구성의 조회·반영을 <strong>두 실제 데이터베이스 위에서</strong> 돌린다.
 *
 * <p>목으로는 확인되지 않는 것이 셋이다: 전량 교체의 삭제·삽입 순서가 유일 제약을 피하는가, 상속 여부가 구성 행의 존재로 갈리는가, 생성 여부가 계약 뷰의 경계·언어를
 * 실제로 가리지 않는가. 셋 다 데이터베이스의 거동이라 여기서만 드러난다.
 *
 * <p>테스트 관리 트랜잭션(롤백)을 쓰지 않는다 — 서비스가 자기 트랜잭션을 열고 <strong>커밋된 뒤의 문면</strong>을 별도 커넥션으로 확인해야 한다. 남은 행은
 * 직접 치운다.
 */
@PostgresSpringBootTest
class BlockLayoutIT {

  @Autowired private BlockLayoutReadService readService;
  @Autowired private BlockLayoutService blockLayoutService;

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
  @DisplayName("작품 기본 구성 조회")
  class AnimeBlockLayout {

    /** 케이스 1 — 한 번도 반영된 적 없는 작품. */
    @Test
    @DisplayName("구성이 없으면 10행 전부 고르지 않은 상태이고 반영 시각이 비어 있다")
    void neverPublished() {
      BlockLayoutResult result = readService.readAnimeBlockLayout(animeId);

      assertThat(result.publishedAt()).isNull();
      assertThat(result.blocks()).hasSize(10);
      assertThat(selected(result)).isEmpty();
    }

    /** 케이스 4 — 시즌별 요약처럼 특정 구간에만 서는 블록이 최신 경계에 없다고 잠기면 안 된다. */
    @Test
    @DisplayName("생성 여부는 경계 회차도 언어도 가리지 않는다")
    void generatedIgnoresBoundaryAndLanguage() {
      generated("season-summary", 1, "en");

      assertThat(generatedCodes(readService.readAnimeBlockLayout(animeId)))
          .as("1화·영어 행 하나만 있어도 그 블록은 만들어진 것이다")
          .containsExactly("season-summary");
    }

    /** 케이스 3 — 계약 뷰에 행이 없는 블록. */
    @Test
    @DisplayName("계약 뷰에 행이 없는 블록은 생성 여부가 거짓이다")
    void ungeneratedBlocksStayFalse() {
      generated("timeline");

      BlockLayoutResult result = readService.readAnimeBlockLayout(animeId);

      assertThat(generatedCodes(result)).containsExactly("timeline");
      assertThat(result.blocks()).hasSize(10);
    }
  }

  @Nested
  @DisplayName("작품 기본 반영")
  class AnimePublish {

    /** 케이스 10. */
    @Test
    @DisplayName("반영하면 그 층에 항목이 그대로 들어간다")
    void publishesItems() {
      generated("clue-board", "character-graph", "timeline");

      assertThat(publishAnime("clue-board", "character-graph", "timeline").appliedBlockCount())
          .isEqualTo(3);
      assertThat(storedAnimeItems()).containsExactly("clue-board", "character-graph", "timeline");
      assertThat(readService.readAnimeBlockLayout(animeId).publishedAt()).isNotNull();
    }

    /** 케이스 7 — 검수 진척이 구성을 막지 않는다. */
    @Test
    @DisplayName("아직 승인되지 않은 블록도 고를 수 있다")
    void acceptsBlocksPendingReview() {
      DashboardFixtures.insertReviewView(
          guideGen(), animeId, 1, "ko", "clue-board", DashboardFixtures.DRAFT);

      assertThat(publishAnime("clue-board").appliedBlockCount()).isEqualTo(1);
    }

    /** 케이스 11 — 여기 없는 블록은 「그대로 둔다」가 아니라 「내린다」다. */
    @Test
    @DisplayName("반영은 전량 교체다 — 요청에 없는 항목은 남지 않는다")
    void replacesEveryItem() {
      generated("clue-board", "character-graph", "timeline", "world-memo", "battle-record");
      publishAnime("clue-board", "character-graph", "timeline", "world-memo", "battle-record");

      publishAnime("timeline", "clue-board");

      assertThat(storedAnimeItems()).containsExactly("timeline", "clue-board");
    }

    /** 케이스 13 — 삭제가 삽입보다 먼저 나가지 않으면 유일 제약에 걸린다. */
    @Test
    @DisplayName("순서를 뒤집어 반영해도 유일 제약에 걸리지 않는다")
    void reordersWithoutViolatingUniqueConstraints() {
      generated("clue-board", "character-graph", "timeline");
      publishAnime("clue-board", "character-graph", "timeline");

      publishAnime("timeline", "clue-board", "character-graph");

      assertThat(storedAnimeItems()).containsExactly("timeline", "clue-board", "character-graph");
    }

    /** 케이스 12 — 아무 블록도 세우지 않겠다는 뜻이며, 구성 행 자체는 남는다. */
    @Test
    @DisplayName("빈 배열 반영은 항목을 0개로 만들고 구성 행은 남긴다")
    void emptyPublishClearsItemsButKeepsTheRow() {
      generated("clue-board");
      publishAnime("clue-board");

      assertThat(publishAnime().appliedBlockCount()).isZero();
      assertThat(storedAnimeItems()).isEmpty();
      assertThat(readService.readAnimeBlockLayout(animeId).publishedAt())
          .as("구성 행이 남아 있으므로 반영 시각도 남는다")
          .isNotNull();
    }

    /** 케이스 19. */
    @Test
    @DisplayName("같은 본문으로 두 번 반영해도 결과가 같다")
    void isIdempotent() {
      generated("clue-board", "timeline");

      assertThat(publishAnime("clue-board", "timeline").appliedBlockCount()).isEqualTo(2);
      assertThat(publishAnime("clue-board", "timeline").appliedBlockCount()).isEqualTo(2);
      assertThat(storedAnimeItems()).containsExactly("clue-board", "timeline");
    }

    /** 케이스 18 — 요청 전체가 거절되고 그 층은 변하지 않는다. */
    @Test
    @DisplayName("미생성 블록이 섞이면 그 층이 그대로 남는다")
    void rejectsUngeneratedBlocksWithoutChangingTheLayer() {
      generated("clue-board");
      publishAnime("clue-board");

      assertThatThrownBy(() -> publishAnime("clue-board", "world-memo"))
          .hasMessageContaining("world-memo");

      assertThat(storedAnimeItems()).containsExactly("clue-board");
    }

    /** 케이스 21 — 한 요청은 한 층만 반영한다. */
    @Test
    @DisplayName("작품 반영이 그 작품의 회차 구성을 건드리지 않는다")
    void doesNotTouchTheEpisodeLayer() {
      generated("clue-board", "timeline");
      long episodeId = firstEpisode();
      publishEpisode(episodeId, "timeline");

      publishAnime("clue-board");

      assertThat(storedEpisodeItems(episodeId)).containsExactly("timeline");
    }
  }

  @Nested
  @DisplayName("회차 층")
  class EpisodeLayer {

    /** 케이스 22 — 상속 중인 회차는 작품 기본 구성을 그대로 받는다. */
    @Test
    @DisplayName("구성 행이 없는 회차는 상속 중이고 작품 층 값을 받는다")
    void inheritsAnimeLayer() {
      generated("clue-board", "timeline");
      publishAnime("clue-board", "timeline");
      long episodeId = firstEpisode();

      EpisodeBlockLayoutResult result = readService.readEpisodeBlockLayout(animeId, episodeId);

      assertThat(result.inherited()).isTrue();
      assertThat(selected(result.layout())).containsExactly("clue-board", "timeline");
    }

    /** 케이스 25 — 반영이 상속에서 직접 설정으로의 전환을 겸한다. */
    @Test
    @DisplayName("상속 중인 회차에 반영하면 그 회차가 직접 설정된다")
    void publishSwitchesFromInheritance() {
      generated("clue-board", "timeline");
      publishAnime("clue-board", "timeline");
      long episodeId = firstEpisode();

      publishEpisode(episodeId, "timeline");

      EpisodeBlockLayoutResult result = readService.readEpisodeBlockLayout(animeId, episodeId);
      assertThat(result.inherited()).isFalse();
      assertThat(selected(result.layout())).containsExactly("timeline");
    }

    /** 케이스 24 — 회차 반영이 작품 기본과 다른 회차를 건드리지 않는다. */
    @Test
    @DisplayName("회차 반영이 작품 기본과 다른 회차를 건드리지 않는다")
    void doesNotTouchOtherLayers() {
      generated("clue-board", "timeline");
      publishAnime("clue-board", "timeline");
      List<Long> episodes = episodes();

      publishEpisode(episodes.get(0), "timeline");

      assertThat(storedAnimeItems()).containsExactly("clue-board", "timeline");
      assertThat(readService.readEpisodeBlockLayout(animeId, episodes.get(1)).inherited()).isTrue();
    }

    /** 케이스 26 — 그 순간부터 그 회차가 작품 기본을 따른다. */
    @Test
    @DisplayName("상속 복귀하면 구성 행이 사라지고 항목도 함께 사라진다")
    void revertRemovesTheOverride() {
      generated("clue-board", "timeline");
      publishAnime("clue-board", "timeline");
      long episodeId = firstEpisode();
      publishEpisode(episodeId, "timeline");

      blockLayoutService.revertEpisodeToInheritance(animeId, episodeId);

      assertThat(storedEpisodeItems(episodeId))
          .as("항목은 데이터베이스의 연쇄 삭제로 사라진다 — 애플리케이션이 지우지 않는다")
          .isEmpty();
      EpisodeBlockLayoutResult result = readService.readEpisodeBlockLayout(animeId, episodeId);
      assertThat(result.inherited()).isTrue();
      assertThat(selected(result.layout())).containsExactly("clue-board", "timeline");
    }

    /** 케이스 27 — 「이미 그 상태다」는 실패가 아니다. */
    @Test
    @DisplayName("이미 상속 중인 회차를 상속으로 되돌려도 오류가 아니다")
    void revertIsIdempotent() {
      long episodeId = firstEpisode();

      blockLayoutService.revertEpisodeToInheritance(animeId, episodeId);
      blockLayoutService.revertEpisodeToInheritance(animeId, episodeId);

      assertThat(readService.readEpisodeBlockLayout(animeId, episodeId).inherited()).isTrue();
    }

    /** 케이스 28 — 빈 배열 반영은 상속 복귀와 다르다. */
    @Test
    @DisplayName("회차에 빈 배열을 반영하면 상속이 아니라 「블록 0개」다")
    void emptyPublishIsNotInheritance() {
      generated("clue-board");
      publishAnime("clue-board");
      long episodeId = firstEpisode();

      publishEpisode(episodeId);

      EpisodeBlockLayoutResult result = readService.readEpisodeBlockLayout(animeId, episodeId);
      assertThat(result.inherited()).as("작품 기본을 따르지 않는다").isFalse();
      assertThat(selected(result.layout())).isEmpty();
    }
  }

  private long firstEpisode() {
    return episodes().getFirst();
  }

  /** 시즌 1의 회차 둘 — 한 회차를 건드려도 다른 회차가 그대로인지 볼 수 있어야 한다. */
  private List<Long> episodes() {
    long seasonId = BlockLayoutFixtures.insertSeason(core(), animeId, 1);
    List<Long> episodeIds = new ArrayList<>();
    episodeIds.add(BlockLayoutFixtures.insertEpisode(core(), animeId, seasonId, 1, 1, "첫 회"));
    episodeIds.add(BlockLayoutFixtures.insertEpisode(core(), animeId, seasonId, 2, 2, "둘째 회"));
    return episodeIds;
  }

  /** 그 블록들이 만들어졌다고 계약 뷰에 적어 둔다 — 최신 경계·한국어의 평범한 모습이다. */
  private void generated(String... blockTypes) {
    for (String blockType : blockTypes) {
      generated(blockType, 1, "ko");
    }
  }

  private void generated(String blockType, int boundaryN, String lang) {
    DashboardFixtures.insertReviewView(
        guideGen(), animeId, boundaryN, lang, blockType, DashboardFixtures.APPROVED);
  }

  private com.yris.admin.blocklayout.dto.interdomain.result.PublishBlockLayoutResult publishAnime(
      String... blockTypes) {
    return blockLayoutService.publishAnimeBlockLayout(animeId, command(blockTypes));
  }

  private void publishEpisode(long episodeId, String... blockTypes) {
    blockLayoutService.publishEpisodeBlockLayout(animeId, episodeId, command(blockTypes));
  }

  private static PublishBlockLayoutCommand command(String... blockTypes) {
    List<PublishBlockLayoutCommand.Item> items = new ArrayList<>();
    for (int index = 0; index < blockTypes.length; index++) {
      items.add(new PublishBlockLayoutCommand.Item(blockTypes[index], index + 1));
    }
    return new PublishBlockLayoutCommand(items);
  }

  /** 저장된 원문을 자리 순으로 — 열거로 되읽으면 변환기의 어긋남이 드러나지 않는다. */
  private List<String> storedAnimeItems() {
    return core()
        .sql(
            """
            SELECT item.block_type
              FROM anime_block_layout_item item
              JOIN anime_block_layout layout ON layout.id = item.layout_id
             WHERE layout.anime_id = :animeId
             ORDER BY item.display_order
            """)
        .param("animeId", animeId)
        .query(String.class)
        .list();
  }

  private List<String> storedEpisodeItems(long episodeId) {
    return core()
        .sql(
            """
            SELECT item.block_type
              FROM episode_block_override_item item
              JOIN episode_block_override override ON override.id = item.override_id
             WHERE override.episode_id = :episodeId
             ORDER BY item.display_order
            """)
        .param("episodeId", episodeId)
        .query(String.class)
        .list();
  }

  private static List<String> selected(BlockLayoutResult result) {
    return result.blocks().stream()
        .filter(BlockLayoutResult.Block::selected)
        .sorted(Comparator.comparingInt(BlockLayoutResult.Block::displayOrder))
        .map(BlockLayoutResult.Block::blockType)
        .toList();
  }

  private static List<String> generatedCodes(BlockLayoutResult result) {
    return result.blocks().stream()
        .filter(BlockLayoutResult.Block::generated)
        .map(BlockLayoutResult.Block::blockType)
        .toList();
  }

  private JdbcClient core() {
    return JdbcClient.create(coreDataSource);
  }

  private JdbcClient guideGen() {
    return JdbcClient.create(guideGenDataSource);
  }
}
