package com.yris.cowatch.discord.service;

import com.yris.cowatch.discord.entity.DiscordConfig;
import com.yris.cowatch.discord.repository.DiscordConfigRepository;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Duration;
import java.util.Optional;
import java.util.function.Supplier;
import javax.sql.DataSource;
import org.springframework.jdbc.datasource.DataSourceUtils;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.StringUtils;

/** 디스코드 설정 행 읽기 — 공개 조회와 맞추기 작업이 부를 때마다 새로 읽는다(캐시 없음). */
@Service
public class DiscordSettings {

  /** RDS 읽기의 소켓 제한 시간 — 읽기가 멈추면 맞추기 스레드가 통째로 멈춘다(Slack 알림 스위치와 같은 이유). */
  static final Duration RDS_READ_TIMEOUT = Duration.ofSeconds(5);

  private final DiscordConfigRepository repository;
  private final TransactionTemplate readOnly;
  private final DataSource dataSource;

  public DiscordSettings(
      DiscordConfigRepository repository,
      PlatformTransactionManager transactionManager,
      DataSource dataSource) {
    this.repository = repository;
    this.readOnly = new TransactionTemplate(transactionManager);
    this.readOnly.setReadOnly(true);
    this.dataSource = dataSource;
  }

  /**
   * @return 초대 주소 — 비었거나 행이 없으면 null
   */
  public String inviteUrl() {
    return read().map(DiscordConfig::getInviteUrl).filter(StringUtils::hasText).orElse(null);
  }

  /**
   * @return 이벤트 스위치
   * @throws IllegalStateException 설정 행이 없다
   * @throws RuntimeException RDS 읽기 실패
   */
  public boolean eventsEnabled() {
    return read()
        .orElseThrow(() -> new IllegalStateException("discord_config row missing"))
        .isEventsEnabled();
  }

  private Optional<DiscordConfig> read() {
    return withReadTimeout(() -> repository.findById(DiscordConfig.ID));
  }

  /** 트랜잭션이 잡은 커넥션에 소켓 제한 시간을 건 뒤 같은 트랜잭션에서 읽는다. 커넥션 풀이 반납 때 원래 값으로 되돌린다. */
  private <T> T withReadTimeout(Supplier<T> query) {
    return readOnly.execute(
        status -> {
          Connection connection = DataSourceUtils.getConnection(dataSource);
          try {
            connection.setNetworkTimeout(Runnable::run, (int) RDS_READ_TIMEOUT.toMillis());
            return query.get();
          } catch (SQLException e) {
            throw new IllegalStateException("cannot set network timeout", e);
          } finally {
            DataSourceUtils.releaseConnection(connection, dataSource);
          }
        });
  }
}
