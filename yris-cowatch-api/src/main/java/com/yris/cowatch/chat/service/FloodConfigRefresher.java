package com.yris.cowatch.chat.service;

import com.yris.cowatch.chat.entity.FloodConfig;
import com.yris.cowatch.chat.repository.FloodConfigRepository;
import io.lettuce.core.api.StatefulRedisConnection;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Duration;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import javax.sql.DataSource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.SmartLifecycle;
import org.springframework.jdbc.datasource.DataSourceUtils;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 설정 갱신 — 서버가 뜬 직후 한 번, 그 뒤 1분마다 RDS 설정 행을 Redis 설정 키로 복사한다. 수락 판정 스크립트는 Redis 설정 키만 읽는다.
 *
 * <p>컨텍스트 수명 주기({@link SmartLifecycle})를 따른다. 싱글턴을 다 만든 뒤에 시작하므로 첫 복사가 아직 만들어지는 중인 빈(트랜잭션 관리자 등)을
 * 다른 스레드에서 끌어오지 않고, 컨텍스트가 멈추면(테스트 컨텍스트 캐시의 멈춤 포함) 복사도 멈췄다가 다시 시작하면 이어 간다.
 *
 * <p>전용 스레드에서 돌아 STOMP 수신 스레드가 RDS를 기다리지 않는다. {@code @Scheduled}를 쓰지 않는 이유는 WebSocket 브로커가 {@code
 * TaskScheduler} 빈을 두어, 스케줄 작업이 브로커 하트비트 스레드를 나눠 쓰게 되기 때문이다.
 *
 * <p>모든 서버가 각자 돈다 — 같은 값을 덮어쓰므로 한 곳만 돌게 조율하지 않는다.
 */
@Slf4j
@Component
public class FloodConfigRefresher implements SmartLifecycle {

  static final Duration INTERVAL = Duration.ofMinutes(1);

  /**
   * 설정 행 읽기의 소켓 제한 시간. {@code scheduleWithFixedDelay}는 앞 실행이 끝나야 다음 실행을 잡으므로 읽기가 멈추면 이후 복사가 전부 멈춘다.
   * 쿼리 제한 시간은 서버에 취소 요청을 보내는 방식이라 네트워크째 끊기면 듣지 않고, JDBC 드라이버는 기본으로 소켓 제한 시간이 없다.
   */
  static final Duration RDS_READ_TIMEOUT = Duration.ofSeconds(5);

  private final FloodConfigRepository repository;
  private final TransactionTemplate readOnly;
  private final DataSource dataSource;
  private final StatefulRedisConnection<String, String> chatRedis;
  private ScheduledExecutorService ticker;

  public FloodConfigRefresher(
      FloodConfigRepository repository,
      PlatformTransactionManager transactionManager,
      DataSource dataSource,
      StatefulRedisConnection<String, String> chatRedis) {
    this.repository = repository;
    this.readOnly = new TransactionTemplate(transactionManager);
    this.readOnly.setReadOnly(true);
    this.dataSource = dataSource;
    this.chatRedis = chatRedis;
  }

  /** 기다리지 않고 첫 복사를 하고, 그 뒤 1분마다 이어 간다. */
  @Override
  public synchronized void start() {
    if (ticker != null) {
      return;
    }
    ticker =
        Executors.newSingleThreadScheduledExecutor(
            Thread.ofPlatform().name("chat-flood-config").daemon().factory());
    ticker.scheduleWithFixedDelay(this::refresh, 0, INTERVAL.toMillis(), TimeUnit.MILLISECONDS);
  }

  /** 진행 중인 복사는 끊고 다음 복사를 잡지 않는다. */
  @Override
  public synchronized void stop() {
    if (ticker != null) {
      ticker.shutdownNow();
      ticker = null;
    }
  }

  @Override
  public synchronized boolean isRunning() {
    return ticker != null;
  }

  /**
   * 한 번 복사한다. 두 값을 {@code HSET} 한 명령으로 함께 써서 반쯤 바뀐 설정이 생기지 않는다.
   *
   * <p>읽기·쓰기가 실패하거나 제한 시간 안에 응답이 없거나 행이 없으면 WARN만 남기고 Redis 설정 키를 그대로 둔다. 예외를 밖으로 내지 않는다 — 주기 작업은
   * 예외 한 번에 멈춘다.
   */
  public void refresh() {
    try {
      Optional<FloodConfig> config = readRow();
      if (config.isEmpty()) {
        log.warn("chat flood config row missing — keeping redis config");
        return;
      }
      chatRedis
          .sync()
          .hset(
              ChatAdmissionScript.CONFIG_KEY,
              Map.of(
                  "windowMs", Integer.toString(config.get().getWindowMs()),
                  "maxCount", Integer.toString(config.get().getMaxCount())));
    } catch (RuntimeException e) {
      log.warn("chat flood config refresh failed — keeping redis config cause={}", e.toString());
    }
  }

  /** 트랜잭션이 잡은 커넥션에 소켓 제한 시간을 건 뒤 같은 트랜잭션에서 행을 읽는다. 커넥션 풀이 반납 때 원래 값으로 되돌리므로 다른 도메인에는 영향이 없다. */
  private Optional<FloodConfig> readRow() {
    return readOnly.execute(
        status -> {
          Connection connection = DataSourceUtils.getConnection(dataSource);
          try {
            connection.setNetworkTimeout(Runnable::run, (int) RDS_READ_TIMEOUT.toMillis());
            return repository.findById(FloodConfig.ID);
          } catch (SQLException e) {
            throw new IllegalStateException("cannot set network timeout", e);
          } finally {
            DataSourceUtils.releaseConnection(connection, dataSource);
          }
        });
  }
}
