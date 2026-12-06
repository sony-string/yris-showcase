package com.yris.admin.publish;

import static org.assertj.core.api.Assertions.assertThat;

import com.yris.admin.DatabaseCleaner;
import com.yris.admin.blocklayout.BlockLayoutFixtures;
import com.yris.admin.publish.dto.interdomain.command.PublishMetaCommand;
import com.yris.admin.publish.dto.interdomain.result.MetaPublishResult;
import com.yris.admin.publish.service.MetaPublishService;
import com.yris.admin.testsupport.PostgresSpringBootTest;
import java.time.Duration;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * 장편 작품의 메타 게시 — <strong>단일 트랜잭션이 8천 행을 감당하는가</strong>(ARCH-FDH-146 §7 · SPEC §7 작업 16).
 *
 * <p>D-6이 작품 단위 원자성을 택하면서 그 대가로 남긴 미지가 «4,000화가 한 트랜잭션에 들어가는가»다. 여기서 그것을 실제로 넣어 보고 소요를 로그로 남긴다.
 *
 * <p><strong>소요에 임계를 걸지 않는다.</strong> CI 기기의 성능이 그대로 실패로 번지는 단언은 결함을 잡는 대신 재실행을 부른다. 이 테스트가 지키는 것은
 * «규모가 커져도 결과가 같다»이고, 시간은 D-6을 다시 열지 판단할 <strong>재료</strong>로만 남긴다 — 그 판단은 SPEC이 하지 않는다.
 */
@PostgresSpringBootTest
class MetaPublishScaleIT {

  private static final Logger LOG = LoggerFactory.getLogger(MetaPublishScaleIT.class);

  /** 장편 실측 규모 — 회차 행과 번역 행이 각각 이만큼이라 한 트랜잭션에 8천 행이 든다. */
  private static final int EPISODE_COUNT = 4_000;

  @Autowired private MetaPublishService metaPublishService;

  @Autowired
  @Qualifier("coreDataSource")
  private DataSource coreDataSource;

  @Autowired
  @Qualifier("guideGenDataSource")
  private DataSource guideGenDataSource;

  @AfterEach
  void clearBothDatabases() {
    PublishFixtures.clear(guideGen());
    new DatabaseCleaner(new JdbcTemplate(coreDataSource)).clear();
  }

  @Test
  @DisplayName("4,000화 작품이 한 트랜잭션으로 적재된다")
  void loadsFourThousandEpisodesInOneTransaction() {
    long animeId = BlockLayoutFixtures.insertAnime(core());
    PublishFixtures.insertSeasonAxisBulk(guideGen(), animeId, 1, 1, EPISODE_COUNT);

    long startedAt = System.nanoTime();
    MetaPublishResult result = metaPublishService.publish(new PublishMetaCommand(animeId));
    Duration elapsed = Duration.ofNanos(System.nanoTime() - startedAt);

    LOG.info(
        "메타 게시 규모 실측 — 회차 {}건 · 번역 {}건 · 소요 {}ms",
        result.addedEpisodeCount(),
        result.addedTranslationCount(),
        elapsed.toMillis());

    assertThat(result.addedEpisodeCount()).isEqualTo(EPISODE_COUNT);
    assertThat(result.addedTranslationCount()).isEqualTo(EPISODE_COUNT);
    assertThat(result.addedSeasonCount()).isEqualTo(1);
    assertThat(countOf("SELECT count(*) FROM episode WHERE anime_id = %d".formatted(animeId)))
        .isEqualTo(EPISODE_COUNT);
    assertThat(
            countOf(
                """
                SELECT count(*) FROM episode e
                 WHERE e.anime_id = %d AND e.title_translation_id IS NOT NULL
                """
                    .formatted(animeId)))
        .as("회차마다 번역 행이 하나씩 붙는다 — 고아도 미연결도 없다")
        .isEqualTo(EPISODE_COUNT);
  }

  /** 재실행이 «더하기만» 한다는 성질은 규모에서도 같다 — 4,000화를 다시 훑어도 증가분이 0이다. */
  @Test
  @DisplayName("장편 작품의 재실행은 증가분 0으로 끝난다")
  void rerunAtScaleAddsNothing() {
    long animeId = BlockLayoutFixtures.insertAnime(core());
    PublishFixtures.insertSeasonAxisBulk(guideGen(), animeId, 1, 1, EPISODE_COUNT);
    metaPublishService.publish(new PublishMetaCommand(animeId));

    long startedAt = System.nanoTime();
    MetaPublishResult rerun = metaPublishService.publish(new PublishMetaCommand(animeId));
    Duration elapsed = Duration.ofNanos(System.nanoTime() - startedAt);

    LOG.info("메타 게시 재실행 규모 실측 — 회차 {}건 대조 · 소요 {}ms", EPISODE_COUNT, elapsed.toMillis());

    assertThat(rerun.addedEpisodeCount()).isZero();
    assertThat(rerun.addedSeasonCount()).isZero();
    assertThat(countOf("SELECT count(*) FROM episode WHERE anime_id = %d".formatted(animeId)))
        .isEqualTo(EPISODE_COUNT);
  }

  private long countOf(String sql) {
    return core().sql(sql).query(Long.class).single();
  }

  private JdbcClient core() {
    return JdbcClient.create(coreDataSource);
  }

  private JdbcClient guideGen() {
    return JdbcClient.create(guideGenDataSource);
  }
}
