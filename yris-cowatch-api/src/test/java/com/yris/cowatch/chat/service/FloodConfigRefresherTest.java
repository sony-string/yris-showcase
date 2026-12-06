package com.yris.cowatch.chat.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.yris.cowatch.chat.entity.FloodConfig;
import com.yris.cowatch.chat.repository.FloodConfigRepository;
import io.lettuce.core.RedisCommandTimeoutException;
import io.lettuce.core.api.StatefulRedisConnection;
import io.lettuce.core.api.sync.RedisCommands;
import java.sql.Connection;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.Executor;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.transaction.PlatformTransactionManager;

/** 설정 갱신 한 번의 동작. RDS·Redis를 흉내 낸다 — 실제 복사 반영과 RDS 응답 없음은 {@code ChatFloodIntegrationTest}가 본다. */
@ExtendWith(OutputCaptureExtension.class)
class FloodConfigRefresherTest {

  private final FloodConfigRepository repository = mock(FloodConfigRepository.class);
  private final DataSource dataSource = mock(DataSource.class);
  private final Connection connection = mock(Connection.class);

  @SuppressWarnings("unchecked")
  private final StatefulRedisConnection<String, String> chatRedis =
      mock(StatefulRedisConnection.class);

  @SuppressWarnings("unchecked")
  private final RedisCommands<String, String> commands = mock(RedisCommands.class);

  private final FloodConfigRefresher refresher =
      new FloodConfigRefresher(
          repository, mock(PlatformTransactionManager.class), dataSource, chatRedis);

  @BeforeEach
  void connect() throws Exception {
    when(dataSource.getConnection()).thenReturn(connection);
  }

  @AfterEach
  void stop() {
    refresher.stop();
  }

  @Test
  @DisplayName("설정 행의 두 값을 Redis 설정 키에 한 명령으로 쓴다")
  void copiesRowToRedis() {
    givenRow(5_000, 3);

    refresher.refresh();

    verify(commands).hset("cowatch:chat:flood-config", Map.of("windowMs", "5000", "maxCount", "3"));
  }

  @Test
  @DisplayName("설정 행은 소켓 제한 시간 5초를 건 커넥션으로 읽는다")
  void readsWithNetworkTimeout() throws Exception {
    givenRow(5_000, 3);

    refresher.refresh();

    verify(connection).setNetworkTimeout(any(Executor.class), eq(5_000));
  }

  @Test
  @DisplayName("기동 완료 뒤 시작하면 기다리지 않고 첫 복사를 한다")
  void copiesRightAfterStart() {
    givenRow(0, 0); // [비공개] 운영 값은 공개 저장소에서 제외

    refresher.start();

    verify(commands, timeout(2_000))
        .hset("cowatch:chat:flood-config", Map.of("windowMs", "0", "maxCount", "0")); // [비공개] 운영 값은 공개 저장소에서 제외
  }

  @Test
  @DisplayName("RDS 읽기가 실패하면 WARN 한 줄만 남기고 Redis 설정 키를 건드리지 않는다")
  void keepsRedisWhenRdsFails(CapturedOutput output) {
    when(repository.findById(FloodConfig.ID))
        .thenThrow(new DataAccessResourceFailureException("rds down"));

    refresher.refresh();

    verifyNoInteractions(chatRedis);
    assertThat(output.getOut().lines().filter(l -> l.contains("WARN")))
        .singleElement()
        .asString()
        .contains("chat flood config refresh failed");
  }

  @Test
  @DisplayName("설정 행이 없으면 WARN을 남기고 Redis 설정 키를 건드리지 않는다")
  void keepsRedisWhenRowMissing(CapturedOutput output) {
    when(repository.findById(FloodConfig.ID)).thenReturn(Optional.empty());

    refresher.refresh();

    verifyNoInteractions(chatRedis);
    assertThat(output.getOut()).contains("chat flood config row missing");
  }

  @Test
  @DisplayName("Redis 쓰기가 실패해도 예외를 밖으로 내지 않는다 — 다음 주기가 계속 돈다")
  void swallowsRedisFailure(CapturedOutput output) {
    givenRow(0, 0);
    when(commands.hset("cowatch:chat:flood-config", Map.of("windowMs", "0", "maxCount", "0")))
        .thenThrow(new RedisCommandTimeoutException("slow"));

    refresher.refresh();

    assertThat(output.getOut()).contains("chat flood config refresh failed");
  }

  private void givenRow(int windowMs, int maxCount) {
    FloodConfig config = mock(FloodConfig.class);
    when(config.getWindowMs()).thenReturn(windowMs);
    when(config.getMaxCount()).thenReturn(maxCount);
    when(repository.findById(FloodConfig.ID)).thenReturn(Optional.of(config));
    when(chatRedis.sync()).thenReturn(commands);
  }
}
