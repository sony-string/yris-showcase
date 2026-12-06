package com.yris.cowatch.common.realtime;

import com.yris.cowatch.common.event.rabbit.BridgeLifecycle;
import com.yris.cowatch.presence.service.PresenceLifecycle;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import org.springframework.boot.test.context.TestComponent;
import org.springframework.boot.web.server.context.WebServerApplicationContext;
import org.springframework.context.SmartLifecycle;
import org.springframework.context.annotation.Bean;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 끄는 순서 관측 — 서버 간 브리지·접속 상태 단계 자리의 느린 수명 빈(1초·2초), 웹 서버 정지 뒤·기록 드레인 뒤를 적는 빈, 2초 걸리는 REST. 앱 소스로만
 * 넘긴다 (애노테이션이 없어 앱이 훑어 가지 않는다). 연결 나눠 닫기는 대역 없이 실제 빈({@link ConnectionDrainer})이 돌고, 브리지·접속 상태 자리는
 * 실제 빈의 단계 상수를 그대로 쓴다 — 실제 단계가 바뀌면 이 순서 테스트도 같이 따라간다.
 *
 * <p>사건은 단조 시계 나노초와 함께 한 목록에 쌓인다 — 테스트 쪽 클라이언트가 적는 사건(REST 응답·닫힘)과 같은 시계다.
 */
class ShutdownProbes {

  /**
   * 사건 하나.
   *
   * @param name 이름
   * @param nanos 단조 시계 나노초
   */
  record Event(String name, long nanos) {}

  static final List<Event> EVENTS = new CopyOnWriteArrayList<>();

  /** 접속 상태 단계가 멈추기 시작할 때 이미 불린 끊김 훅 수. */
  static volatile long disconnectsAtPresence = -1;

  static void record(String name) {
    EVENTS.add(new Event(name, System.nanoTime()));
  }

  static void reset() {
    EVENTS.clear();
    disconnectsAtPresence = -1;
  }

  /** 멈출 때 사건을 적고 정해진 시간만큼 걸리는 수명 빈. */
  static final class Phase implements SmartLifecycle {

    private final String name;
    private final int phase;
    private final long stopMillis;
    private final Runnable onStop;
    private volatile boolean running;

    Phase(String name, int phase, long stopMillis, Runnable onStop) {
      this.name = name;
      this.phase = phase;
      this.stopMillis = stopMillis;
      this.onStop = onStop;
    }

    @Override
    public void start() {
      running = true;
    }

    @Override
    public void stop() {
      record(name);
      onStop.run();
      try {
        Thread.sleep(stopMillis);
      } catch (InterruptedException e) {
        Thread.currentThread().interrupt();
      }
      running = false;
    }

    @Override
    public boolean isRunning() {
      return running;
    }

    @Override
    public int getPhase() {
      return phase;
    }
  }

  /**
   * 2초 걸리는 요청 — 웹 요청 마무리 단계가 이것을 기다린다. 테스트가 직접 띄우는 앱은 패키지를 훑어 이 클래스를 올린다. 테스트 컴포넌트라
   * {@code @SpringBootTest} 컨텍스트는 건너뛴다.
   */
  @RestController
  @TestComponent
  static class SlowController {

    @GetMapping("/test/slow")
    String slow() throws InterruptedException {
      Thread.sleep(2000);
      return "ok";
    }
  }

  @Bean
  SlowController slowController() {
    return new SlowController();
  }

  /** 서버 간 브리지 정지 자리 — 실제 브리지 수명 빈과 같은 단계다(이 테스트의 {@code stub} 앱에는 브리지가 없다). */
  @Bean
  Phase bridgePhase() {
    return new Phase("bridge", BridgeLifecycle.PHASE, 1000, () -> {});
  }

  /** 접속 상태 정지 자리 — 실제 접속 상태 수명 빈과 같은 단계다. */
  @Bean
  Phase presencePhase(RealtimeProbes.RecordingLifecycle lifecycle) {
    return new Phase(
        "presence",
        PresenceLifecycle.PHASE,
        2000,
        () -> disconnectsAtPresence = lifecycle.count("disconnected"));
  }

  @Bean
  Phase afterWebServer() {
    return new Phase(
        "web-stopped", WebServerApplicationContext.START_STOP_LIFECYCLE_PHASE - 1, 0, () -> {});
  }

  @Bean
  Phase afterRecordDrain() {
    return new Phase(
        "record-drained",
        WebServerApplicationContext.START_STOP_LIFECYCLE_PHASE - 1025,
        0,
        () -> {});
  }
}
