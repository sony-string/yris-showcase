package com.yris.cowatch.common.realtime;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.springframework.context.SmartLifecycle;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.CloseStatus;

/**
 * 재배포 나눠 닫기 — 종료 신호 뒤 그때 열린 연결을 섞어 {@code drain.interval}마다 균등 묶음으로 1012를 보내, {@code
 * drain.duration}에 걸쳐 닫는다. 한꺼번에 닫으면 모든 클라이언트가 같은 순간 다른 태스크로 재접속해 몰린다.
 *
 * <p>끄는 순서는 웹 요청 마무리 뒤·웹 서버 정지 전이다. 서버 간 브리지·접속 상태 정지는 이보다 뒤다(끊김 훅이 먼저 끝난다). 마지막 묶음의 닫기가 끝나면(상한
 * {@code drain.duration} + 2초) 다음 단계로 넘긴다. 남은 연결은 스프링이 1001로 닫는다. 종료 전체의 최악 합과 그것이 컨테이너 종료 대기 안에
 * 드는지는 application.yaml의 종료 설정({@code spring.lifecycle}) 주석에만 적는다.
 */
@Component
public class ConnectionDrainer implements SmartLifecycle {

  static final Duration CLOSE_GRACE = Duration.ofSeconds(2);

  private final SocketTable sockets;
  private final SessionCloser closer;
  private final RealtimeTimer timer;
  private final RealtimeProperties properties;
  private volatile boolean running;

  public ConnectionDrainer(
      SocketTable sockets,
      SessionCloser closer,
      RealtimeTimer timer,
      RealtimeProperties properties) {
    this.sockets = sockets;
    this.closer = closer;
    this.timer = timer;
    this.properties = properties;
  }

  @Override
  public void start() {
    running = true;
  }

  @Override
  public void stop() {
    CompletableFuture<Void> done = new CompletableFuture<>();
    stop(() -> done.complete(null));
    try {
      done.get(properties.drain().duration().plus(CLOSE_GRACE).toMillis(), TimeUnit.MILLISECONDS);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
    } catch (java.util.concurrent.ExecutionException | java.util.concurrent.TimeoutException e) {
      // 상한까지 기다렸다 — 남은 연결은 스프링이 닫는다.
    }
  }

  @Override
  public void stop(Runnable callback) {
    running = false;
    List<String> open = new ArrayList<>(sockets.openIds());
    if (open.isEmpty()) {
      callback.run();
      return;
    }
    Collections.shuffle(open);
    Duration duration = properties.drain().duration();
    Duration interval = properties.drain().interval();
    int batches = (int) Math.max(1, duration.toNanos() / Math.max(1, interval.toNanos()));
    int perBatch = (int) Math.ceil(open.size() / (double) batches);
    AtomicBoolean finished = new AtomicBoolean();
    Runnable finish =
        () -> {
          if (finished.compareAndSet(false, true)) {
            callback.run();
          }
        };
    int scheduled = 0;
    for (int from = 0, batch = 0; from < open.size(); from += perBatch, batch++) {
      List<String> ids = open.subList(from, Math.min(from + perBatch, open.size()));
      boolean last = from + perBatch >= open.size();
      Runnable close =
          () -> {
            ids.forEach(id -> closer.close(id, CloseStatus.SERVICE_RESTARTED, "drain"));
            if (last) {
              awaitClosed(open, finish);
            }
          };
      if (timer.schedule(close, interval.multipliedBy(batch)) == null) {
        close.run();
      }
      scheduled++;
    }
    if (scheduled == 0) {
      finish.run();
    }
    timer.schedule(finish, duration.plus(CLOSE_GRACE));
  }

  /** 마지막 묶음 뒤 — 닫기가 모두 끝났는지 짧게 다시 보며 기다린다(상한은 위의 예약이 지킨다). */
  private void awaitClosed(List<String> ids, Runnable finish) {
    java.util.Set<String> open = new java.util.HashSet<>(sockets.openIds());
    if (ids.stream().noneMatch(open::contains)) {
      finish.run();
      return;
    }
    if (timer.schedule(() -> awaitClosed(ids, finish), Duration.ofMillis(20)) == null) {
      finish.run();
    }
  }

  @Override
  public boolean isRunning() {
    return running;
  }

  @Override
  public int getPhase() {
    return RealtimeLifecycle.DRAIN;
  }
}
