package com.yris.admin.member;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 동시 저장 — 잠금 순서({@code users} → {@code user_profiles})와 잠근 행 값 비교가 겹친 쓰기를 어떻게 가르는가(LD-3, 케이스
 * 57~59).
 *
 * <p>순서를 시간에 맡기지 않는다. 다른 연결이 행을 잡은 채로 요청을 보내고, 그 요청이 <strong>실제로 잠금을 기다리는 것</strong>을 {@code
 * pg_locks}의 {@code granted = false} 행으로 확인한 뒤에야 다른 연결을 커밋한다.
 */
class MemberConcurrencyIT extends MemberIntegrationTest {

  private final ExecutorService threads = Executors.newFixedThreadPool(2);

  @AfterEach
  void stopThreads() {
    threads.shutdownNow();
  }

  @Test
  @DisplayName("케이스 57 — 회원 저장이 커밋 전일 때 B: 잠금을 기다렸다가 409, 행은 메오 그대로")
  void waitsForMemberSaveThenRejects() throws Exception {
    Member a = memberA();

    Reply reply =
        whileHolding(
            "UPDATE user_profiles SET nickname = '메오' WHERE user_id = ?",
            a.userId(),
            () -> change(a.uidText(), bodyB()));

    assertThat(reply.status()).isEqualTo(409);
    assertThat(reply.type()).isEqualTo("member-nickname-changed");
    assertThat(profileRow(a).get("nickname")).isEqualTo("메오");
    assertThat(auditCount("users.nickname_change")).isZero();
  }

  @Test
  @DisplayName("케이스 58 — 탈퇴 저장이 커밋 전일 때 B: 잠금을 기다렸다가 404 member-withdrawn, 프로필 그대로")
  void waitsForWithdrawalThenRejects() throws Exception {
    Member a = memberA();
    Map<String, Object> before = profileRow(a);

    Reply reply =
        whileHolding(
            "UPDATE users SET deleted_at = now() WHERE id = ?",
            a.userId(),
            () -> change(a.uidText(), bodyB()));

    assertThat(reply.status()).isEqualTo(404);
    assertThat(reply.type()).isEqualTo("member-withdrawn");
    assertUnchanged(a, before);
  }

  @Test
  @DisplayName("케이스 59 — 두 어드민이 같은 B 를 동시에: 200 하나 + 409 하나, 변경 행 1개")
  void serializesConcurrentAdmins() throws Exception {
    Member a = memberA();
    CyclicBarrier start = new CyclicBarrier(2);
    Callable<Reply> kyp =
        () -> {
          start.await(10, TimeUnit.SECONDS);
          return change(a.uidText(), bodyB(), KYP);
        };
    Callable<Reply> lee =
        () -> {
          start.await(10, TimeUnit.SECONDS);
          return change(a.uidText(), bodyB(), LEE);
        };

    List<Future<Reply>> futures = threads.invokeAll(List.of(kyp, lee), 30, TimeUnit.SECONDS);
    List<Reply> replies = List.of(futures.get(0).get(), futures.get(1).get());

    assertThat(replies).extracting(Reply::status).containsExactlyInAnyOrder(200, 409);
    assertThat(replies)
        .filteredOn(reply -> reply.status() == 409)
        .singleElement()
        .extracting(Reply::type)
        .isEqualTo("member-nickname-changed");
    assertThat(auditCount("users.nickname_change")).isEqualTo(1);
  }

  /**
   * 다른 연결이 {@code sql}로 행을 잡은 채 {@code request}를 보내고, 그 요청이 잠금을 기다리는 것을 확인한 뒤 커밋한다.
   *
   * @return 커밋 뒤에 돌아온 응답
   */
  private Reply whileHolding(String sql, long userId, Callable<Reply> request) throws Exception {
    try (Connection holder = coreDataSource.getConnection()) {
      holder.setAutoCommit(false);
      try (PreparedStatement statement = holder.prepareStatement(sql)) {
        statement.setLong(1, userId);
        assertThat(statement.executeUpdate()).isEqualTo(1);
      }
      long waitingBefore = waitingLocks();
      Future<Reply> reply = threads.submit(request);
      awaitWaitingLock(waitingBefore, reply);
      holder.commit();
      return reply.get(30, TimeUnit.SECONDS);
    }
  }

  /** 요청이 잠금 대기에 들어갈 때까지 {@code pg_locks}를 본다 — 끝나 버리면(대기 없이 통과) 그 사실로 실패한다. */
  private void awaitWaitingLock(long waitingBefore, Future<Reply> reply) throws Exception {
    long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
    while (System.nanoTime() < deadline) {
      if (waitingLocks() > waitingBefore) {
        return;
      }
      assertThat(reply.isDone()).as("요청이 잠금을 기다리지 않고 끝났다: %s", reply).isFalse();
      Thread.onSpinWait();
    }
    throw new AssertionError("20초 안에 잠금 대기가 보이지 않았다");
  }

  /**
   * {@code yris_core} 세션들이 아직 얻지 못한 잠금 수.
   *
   * <p>행 잠금 대기는 상대 트랜잭션 ID 잠금({@code transactionid})으로 나타나고 그 행에는 DB가 없다 — 그래서 DB가 아니라 세션으로 거른다.
   */
  private long waitingLocks() {
    return coreDb
        .sql(
            """
            SELECT count(*) FROM pg_locks l
              JOIN pg_stat_activity a ON a.pid = l.pid
             WHERE NOT l.granted AND a.datname = current_database()
            """)
        .query(Long.class)
        .single();
  }
}
