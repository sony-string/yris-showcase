package com.yris.cowatch.room;

import static com.yris.cowatch.common.stub.StubFixtures.R1;
import static com.yris.cowatch.common.stub.StubFixtures.R1_UID;
import static com.yris.cowatch.common.stub.StubFixtures.U2;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.yris.cowatch.TestcontainersConfiguration;
import com.yris.cowatch.room.repository.RoomRepository;
import com.yris.cowatch.room.repository.RoomRowRepository;
import java.sql.Connection;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import javax.sql.DataSource;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.CannotGetJdbcConnectionException;
import org.springframework.transaction.CannotCreateTransactionException;

/** 인프라 장애에서의 앱 동작 — 헬스는 앱 생존만 보고, DB 대기는 상한에서 끊는다. */
class RoomInfraIntegrationTest extends RoomIntegrationTestSupport {

  @Autowired DataSource dataSource;
  @Autowired RoomRepository rooms;
  @Autowired RoomRowRepository rows;

  @Nested
  @DisplayName("헬스")
  class Health {

    @Test
    @DisplayName("Redis 컨테이너가 멈춰도 헬스는 200 UP이고, 풀린 뒤 Redis가 다시 응답한다")
    void ignoresRedis() {
      TestcontainersConfiguration.pauseRedis();
      try {
        assertHealthUp();
      } finally {
        TestcontainersConfiguration.unpauseRedis();
      }
      assertThat(redis.getConnectionFactory().getConnection().ping()).isEqualTo("PONG");
    }

    @Test
    @DisplayName("DB 컨테이너가 멈춰도 헬스는 200 UP이고, 풀린 뒤 DB가 다시 응답한다")
    void ignoresDatabase() {
      TestcontainersConfiguration.pausePostgres();
      try {
        assertHealthUp();
      } finally {
        TestcontainersConfiguration.unpausePostgres();
      }
      assertThat(jdbc.sql("SELECT 1").query(Integer.class).single()).isEqualTo(1);
    }

    private void assertHealthUp() {
      assertThat(mvc.get().uri("/actuator/health"))
          .hasStatus(HttpStatus.OK)
          .bodyJson()
          .extractingPath("$.status")
          .isEqualTo("UP");
    }
  }

  @Nested
  @DisplayName("DB 대기 상한")
  class DatabaseLimits {

    @Test
    @DisplayName("다른 연결이 room 테이블을 잠그면 복구 조회(JPA)와 방장 교체 UPDATE(JdbcClient)가 약 2초 뒤 시간 초과로 끊긴다")
    void timesOutLockedQueries() throws Exception {
      try (Connection locker = dataSource.getConnection()) {
        locker.setAutoCommit(false);
        locker.createStatement().execute("LOCK TABLE room IN ACCESS EXCLUSIVE MODE");
        try {
          assertFailsWithin(
              () -> rooms.findByRoomUid(R1_UID),
              Duration.ofSeconds(2),
              QueryTimeoutException.class);
          assertFailsWithin(
              () -> rows.changeHostIfExpected(R1_UID, U2, 0, Instant.now()),
              Duration.ofSeconds(2),
              QueryTimeoutException.class);
        } finally {
          locker.rollback();
        }
      }
    }

    @Test
    @DisplayName("연결 풀을 모두 붙잡은 채로 요청하면 약 3초 뒤 연결 대기 실패로 끊긴다")
    void failsWhenPoolExhausted() throws Exception {
      List<Connection> held = new ArrayList<>();
      try {
        while (true) {
          try {
            held.add(dataSource.getConnection());
          } catch (java.sql.SQLException exhausted) {
            break;
          }
        }
        assertFailsWithin(
            () -> rows.find(R1_UID), Duration.ofSeconds(3), CannotGetJdbcConnectionException.class);
      } finally {
        for (Connection connection : held) {
          connection.close();
        }
      }
      assertThat(get(U2, R1)).hasStatusOk();
    }

    @Test
    @DisplayName("DB가 응답 없이 멈추면 복구 조회(JPA)가 약 5초 뒤 끊기고, 풀린 뒤 DB가 다시 응답한다")
    void failsWhenDatabaseHangs() {
      TestcontainersConfiguration.pausePostgres();
      try {
        // 쉬던 연결이면 풀의 검사에서, 트랜잭션을 여는 중이면 트랜잭션 시작에서 끊긴다 — 어느 쪽이든 약 5초다.
        assertFailsWithin(
            () -> rooms.findByRoomUid(R1_UID),
            Duration.ofSeconds(5),
            DataAccessResourceFailureException.class,
            CannotCreateTransactionException.class);
      } finally {
        TestcontainersConfiguration.unpausePostgres();
      }
      assertThat(jdbc.sql("SELECT 1").query(Integer.class).single()).isEqualTo(1);
    }

    @SafeVarargs
    private void assertFailsWithin(
        org.assertj.core.api.ThrowableAssert.ThrowingCallable call,
        Duration limit,
        Class<? extends Throwable>... expected) {
      long started = System.nanoTime();
      assertThatThrownBy(call).isInstanceOfAny(expected);
      Duration took = Duration.ofNanos(System.nanoTime() - started);
      assertThat(took).isBetween(limit.minusMillis(500), limit.plusSeconds(2));
    }
  }
}
