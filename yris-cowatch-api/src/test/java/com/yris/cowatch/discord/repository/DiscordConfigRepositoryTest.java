package com.yris.cowatch.discord.repository;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.yris.cowatch.discord.entity.DiscordConfig;
import com.yris.cowatch.testsupport.PostgresDataJpaTest;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;

@PostgresDataJpaTest
class DiscordConfigRepositoryTest {

  @Autowired DiscordConfigRepository repository;
  @Autowired JdbcTemplate jdbc;

  @Test
  @DisplayName("마이그레이션이 링크 없음·스위치 꺼짐 한 행을 넣는다")
  void seedsEmptyRow() {
    DiscordConfig config = repository.findById(DiscordConfig.ID).orElseThrow();

    assertThat(config.getInviteUrl()).isNull();
    assertThat(config.isEventsEnabled()).isFalse();
  }

  @Test
  @DisplayName("두 번째 행은 넣을 수 없다")
  void rejectsSecondRow() {
    assertThatThrownBy(
            () -> jdbc.update("INSERT INTO discord_config (id, events_enabled) VALUES (2, true)"))
        .isInstanceOf(DataIntegrityViolationException.class);
  }

  @Test
  @DisplayName("편성 표에 이벤트 ID 칸과 취소·이벤트 있음 부분 색인이 생긴다")
  void addsSlotColumnAndIndex() {
    assertThat(
            jdbc.queryForObject(
                "SELECT indexdef FROM pg_indexes WHERE indexname ="
                    + " 'idx_schedule_slot_discord_cancelled'",
                String.class))
        .contains("(cancelled_at IS NOT NULL)")
        .contains("(discord_event_id IS NOT NULL)");
  }
}
