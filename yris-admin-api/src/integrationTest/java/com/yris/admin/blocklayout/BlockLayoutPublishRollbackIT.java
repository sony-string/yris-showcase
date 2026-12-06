package com.yris.admin.blocklayout;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;

import com.yris.admin.DatabaseCleaner;
import com.yris.admin.blocklayout.dto.interdomain.command.PublishBlockLayoutCommand;
import com.yris.admin.blocklayout.service.BlockLayoutService;
import com.yris.admin.crossdb.core.repository.AnimeBlockLayoutItemRepository;
import com.yris.admin.dashboard.DashboardFixtures;
import com.yris.admin.testsupport.PostgresSpringBootTest;
import java.util.ArrayList;
import java.util.List;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

/**
 * 케이스 20 — 반영이 도중에 실패하면 그 층이 요청 이전 상태로 남는다.
 *
 * <p>이 확인에는 <strong>실패를 심는 수단</strong>이 필요하다. 전량 교체는 삭제와 삽입이 한 트랜잭션 안에서 이어지므로, 삭제가 나간 뒤 삽입이 터지는 순간을
 * 만들지 않으면 「삭제만 남는」 실패 모드가 검사되지 않는다 — 재시도 장치를 두지 않는 근거가 롤백 하나이기 때문에(D-7) 그 하나가 실제로 도는지를 봐야 한다.
 *
 * <p>클래스를 따로 두는 것은 스파이가 컨텍스트를 갈라 놓기 때문이다. 같은 클래스에 두면 정상 경로 테스트까지 이 컨텍스트를 쓰게 된다.
 */
@PostgresSpringBootTest
class BlockLayoutPublishRollbackIT {

  @Autowired private BlockLayoutService blockLayoutService;

  @MockitoSpyBean private AnimeBlockLayoutItemRepository animeBlockLayoutItemRepository;

  @Autowired
  @Qualifier("coreDataSource")
  private DataSource coreDataSource;

  @Autowired
  @Qualifier("guideGenDataSource")
  private DataSource guideGenDataSource;

  private long animeId;

  @BeforeEach
  void publishInitialLayout() {
    animeId = BlockLayoutFixtures.insertAnime(core());
    for (String blockType : List.of("clue-board", "timeline")) {
      DashboardFixtures.insertReviewView(
          guideGen(), animeId, 1, "ko", blockType, DashboardFixtures.APPROVED);
    }
    blockLayoutService.publishAnimeBlockLayout(animeId, command("clue-board", "timeline"));
  }

  @AfterEach
  void clearFixtures() {
    new DatabaseCleaner(new JdbcTemplate(coreDataSource)).clear();
    DashboardFixtures.clear(guideGen());
  }

  @Test
  @DisplayName("삽입이 터지면 앞선 삭제까지 함께 되돌아간다")
  void rollsBackTheDeleteWhenTheInsertFails() {
    doThrow(new IllegalStateException("반영 도중 실패"))
        .when(animeBlockLayoutItemRepository)
        .saveAll(any());

    assertThatThrownBy(
            () -> blockLayoutService.publishAnimeBlockLayout(animeId, command("timeline")))
        .isInstanceOf(IllegalStateException.class);

    assertThat(storedItems())
        .as("일괄 삭제 질의가 이미 실행됐어도 트랜잭션이 되돌아가면 옛 항목이 그대로 남는다")
        .containsExactly("clue-board", "timeline");
  }

  private List<String> storedItems() {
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

  private static PublishBlockLayoutCommand command(String... blockTypes) {
    List<PublishBlockLayoutCommand.Item> items = new ArrayList<>();
    for (int index = 0; index < blockTypes.length; index++) {
      items.add(new PublishBlockLayoutCommand.Item(blockTypes[index], index + 1));
    }
    return new PublishBlockLayoutCommand(items);
  }

  private JdbcClient core() {
    return JdbcClient.create(coreDataSource);
  }

  private JdbcClient guideGen() {
    return JdbcClient.create(guideGenDataSource);
  }
}
