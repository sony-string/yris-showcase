package com.yris.cowatch.common.profile;

import com.yris.cowatch.common.profile.GuestAccessLedger.GuestAccess;
import java.time.Clock;
import java.time.Duration;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import lombok.extern.slf4j.Slf4j;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * 비회원이 방 입장(REST)이나 실시간 연결로 들어올 때 — 이름을 명부에 남기고, 접속을 DB 기록부에 남기고, 운영 기록을 한 줄 쓴다.
 *
 * <p>운영 기록은 전용 로거 {@value #ACCESS_LOGGER}로 쓴다. 이 서버의 공통·방·접속 상태 로그는 IP와 User-Agent를 가리는데, 이 기록은 그
 * 둘을 남기는 것이 목적이다 — 비회원은 계정이 없어 문제가 된 비회원을 거슬러 찾을 원천이 접속 정보뿐이다. 그래서 IP는 이 두 때(입장·연결)에만 남기고 메시지마다 붙이지
 * 않는다. 번호·방·IP·User-Agent 말고는 싣지 않는다(이름도 싣지 않는다).
 *
 * <p>명부·기록부 쓰기가 실패해도 입장·연결을 막지 않는다 — 이름이 비어 보이거나 접속 한 번이 빠질 뿐이고, 다음 입장·연결이 다시 쓴다. 실패는 WARN으로 남긴다.
 * 운영 기록 줄은 기록부와 별개로 늘 쓴다.
 *
 * <p>기록부 쓰기(RDS)는 이 빈의 작은 전용 실행기로 넘긴다. 부르는 쪽은 실시간 연결의 수신 스레드(서버 전체가 나눠 쓴다)와 REST 요청 스레드라, RDS가 느릴 때
 * 비회원 재접속이 몰리면 수신 스레드가 차서 회원 채팅까지 멈춘다. 큐가 가득 차면 그 기록을 버리고 WARN을 남긴다 — 같은 접속을 한 번으로 치는 표지는 기록부가 쓸 때
 * 걸므로, 버린 기록은 표지 없이 끝나 다음 입장·연결이 다시 쓴다. 명부(Redis)와 운영 기록 줄은 동기다 — 이름은 구독 전에 있어야 한다.
 */
@Slf4j
@Component
public class GuestArrivals implements DisposableBean {

  /** 기록부 실행기 스레드 수. */
  static final int LEDGER_THREADS = 2;

  /** 기록부 실행기 대기열 상한 — 넘치면 버린다. */
  static final int LEDGER_QUEUE = 1_000;

  /** 멈출 때 남은 기록을 쓰기를 기다리는 한도. */
  static final Duration STOP_GRACE = Duration.ofSeconds(2);

  /** 비회원 접속 기록 로거 — 운영 로그 가림({@code LogMasker})의 대상 밖이다. */
  static final String ACCESS_LOGGER = "yris.guest-access";

  private static final Logger ACCESS_LOG = LoggerFactory.getLogger(ACCESS_LOGGER);

  private final GuestDirectory directory;
  private final GuestAccessLedger ledger;
  private final Clock clock;
  private final ExecutorService ledgerWriter;

  @Autowired
  public GuestArrivals(GuestDirectory directory, GuestAccessLedger ledger, Clock clock) {
    this(directory, ledger, clock, LEDGER_THREADS, LEDGER_QUEUE);
  }

  /** 실행기 크기를 정하는 생성자 — 대기열이 넘칠 때를 보는 단위 시험용이다. */
  GuestArrivals(
      GuestDirectory directory,
      GuestAccessLedger ledger,
      Clock clock,
      int threads,
      int queueCapacity) {
    this.directory = directory;
    this.ledger = ledger;
    this.clock = clock;
    this.ledgerWriter =
        new ThreadPoolExecutor(
            threads,
            threads,
            0L,
            TimeUnit.MILLISECONDS,
            new ArrayBlockingQueue<>(queueCapacity),
            Thread.ofPlatform().name("guest-access-", 0).daemon().factory(),
            new ThreadPoolExecutor.AbortPolicy());
  }

  /**
   * 비회원이 방 입장을 요청했다 — 입장 판정보다 먼저 부른다. 새 참여의 입장 알림이 이 이름을 읽는다.
   *
   * @param guest 토큰의 이름 — {@code userId}가 비회원 번호다
   * @param roomId 입장하려는 방
   * @param clientIp 접속 IP
   * @param userAgent User-Agent. 없으면 null
   */
  public void joining(DisplayName guest, String roomId, String clientIp, String userAgent) {
    remember(guest);
    record(
        new GuestAccess(
            guest.userId(), GuestAccess.Kind.JOIN, roomId, clientIp, userAgent, clock.instant()));
    ACCESS_LOG
        .atInfo()
        .setMessage("guest.join")
        .addKeyValue("guestId", guest.userId())
        .addKeyValue("roomId", roomId)
        .addKeyValue("clientIp", clientIp)
        .addKeyValue("userAgent", userAgent)
        .log();
  }

  /**
   * 비회원의 실시간 연결을 받아들였다.
   *
   * @param guest 토큰의 이름
   * @param clientIp 핸드셰이크의 접속 IP
   * @param userAgent 핸드셰이크의 User-Agent. 없으면 null
   */
  public void connected(DisplayName guest, String clientIp, String userAgent) {
    remember(guest);
    record(
        new GuestAccess(
            guest.userId(), GuestAccess.Kind.CONNECT, null, clientIp, userAgent, clock.instant()));
    ACCESS_LOG
        .atInfo()
        .setMessage("guest.connect")
        .addKeyValue("guestId", guest.userId())
        .addKeyValue("clientIp", clientIp)
        .addKeyValue("userAgent", userAgent)
        .log();
  }

  private void record(GuestAccess access) {
    try {
      ledgerWriter.execute(() -> write(access));
    } catch (RejectedExecutionException e) {
      log.warn("guest access record dropped — ledger queue full kind={}", access.kind());
    }
  }

  private void write(GuestAccess access) {
    try {
      ledger.record(access);
    } catch (RuntimeException e) {
      log.warn(
          "guest access record failed — {} kept without it cause={}",
          access.kind(),
          e.getClass().getName());
    }
  }

  /** 멈출 때 대기열에 남은 기록을 잠시 기다려 쓴다 — 못 쓴 것은 버린다. */
  @Override
  public void destroy() {
    ledgerWriter.shutdown();
    try {
      if (!ledgerWriter.awaitTermination(STOP_GRACE.toMillis(), TimeUnit.MILLISECONDS)) {
        ledgerWriter.shutdownNow();
      }
    } catch (InterruptedException e) {
      ledgerWriter.shutdownNow();
      Thread.currentThread().interrupt();
    }
  }

  private void remember(DisplayName guest) {
    try {
      directory.remember(guest);
    } catch (RuntimeException e) {
      log.warn("guest directory write failed — name may be blank cause={}", e.getClass().getName());
    }
  }
}
