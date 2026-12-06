package com.yris.cowatch.room.service;

import com.yris.cowatch.common.room.RoomCloseDrain;
import com.yris.cowatch.common.stub.StubFixtures;
import com.yris.cowatch.room.repository.RoomFixtureRepository;
import com.yris.cowatch.room.repository.RoomRedisRepository;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;

/**
 * 대체 구현의 고정 방을 기동 때 넣고, 초기화 요청에 처음 상태로 되돌린다. {@code stub} 프로파일에서만 뜬다.
 *
 * <p>초기화는 열린 방마다 쓰기 포트로 {@code RESET} 종료를 부른 뒤(연결·알림이 실제와 같은 길로 정리되게) 고정 방의 참여 행·방 행을 지우고 다시 넣는다.
 *
 * <p>그 전에 기록 실행기가 빌 때까지 최대 5초 기다리고(넘으면 WARN 뒤 진행), 보류 목록에서 고정 방(R1~R3) 항목을 지운다. 초기화가 도는 동안 보류 반영은
 * 건너뛴다. 늦게 도착한 강퇴 기록이 다시 넣은 참여 행에 강퇴를 찍지 않게 하려는 것이다. 고정 사용자 U1~U4의 입장 코드 시도 횟수도 지운다.
 *
 * <p>방을 끝낸 뒤 행을 다시 넣기 전에 종료 뒤처리(종료 알림·접속 상태 키 청소)가 다 끝나기를 최대 5초 기다린다(넘으면 WARN 뒤 진행). 뒤처리는 방의 RDS
 * 상태를 다시 읽어 열린 방이면 건너뛰므로, 먼저 다시 넣으면 끝낸 방의 {@code RESET} 알림이 나가지 않는다.
 */
@Slf4j
@Service
@Profile("stub")
public class StubRoomFixtures implements ApplicationRunner {

  /** 초기화가 기록 실행기를 기다리는 한도. */
  static final Duration RECORD_WAIT = Duration.ofSeconds(5);

  /** 초기화가 종료 뒤처리를 기다리는 한도. */
  static final Duration CLOSE_WAIT = Duration.ofSeconds(5);

  private final RoomFixtureRepository fixtures;
  private final RoomLifecycle lifecycle;
  private final RoomRecordDispatcher records;
  private final RoomRedisRepository redis;
  private final ObjectProvider<RoomCloseDrain> closeDrain;
  private final Clock clock;

  public StubRoomFixtures(
      RoomFixtureRepository fixtures,
      RoomLifecycle lifecycle,
      RoomRecordDispatcher records,
      RoomRedisRepository redis,
      ObjectProvider<RoomCloseDrain> closeDrain,
      Clock clock) {
    this.fixtures = fixtures;
    this.lifecycle = lifecycle;
    this.records = records;
    this.redis = redis;
    this.closeDrain = closeDrain;
    this.clock = clock;
  }

  @Override
  public void run(ApplicationArguments args) {
    fixtures.insert(clock.instant());
  }

  /** 열린 방을 전부 {@code RESET}으로 끝내고 고정 방을 처음 상태로 되돌린다. */
  public void reset() {
    records.runWithFlushPaused(
        () -> {
          if (!records.awaitIdle(RECORD_WAIT)) {
            log.warn("stub reset proceeding while room records are still being written");
          }
          records.discardPending(List.of(StubFixtures.R1, StubFixtures.R2, StubFixtures.R3));
          // 앞 시험의 틀린 입장 코드가 남아 초기화 뒤에도 429가 나지 않게 고정 사용자와 비회원 IP의 시도 횟수를 지운다.
          redis.clearJoinAttempts(StubFixtures.USERS.values());
          redis.clearIpJoinAttempts();
          fixtures.liveRoomUids().forEach(uid -> lifecycle.end(RoomIds.of(uid), "RESET"));
          closeDrain.ifAvailable(this::awaitClosed);
          fixtures.delete();
          fixtures.insert(clock.instant());
        });
  }

  private void awaitClosed(RoomCloseDrain drain) {
    if (!drain.awaitIdle(CLOSE_WAIT)) {
      log.warn("stub reset proceeding while room close follow-ups are still running");
    }
  }
}
