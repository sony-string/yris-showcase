package com.yris.cowatch.presence;

import com.yris.cowatch.common.event.RoomEventBus;
import com.yris.cowatch.presence.service.DelegationOutcome;
import com.yris.cowatch.presence.service.EmptyRoomHandler;
import com.yris.cowatch.presence.service.EmptyRoomOutcome;
import com.yris.cowatch.presence.service.GraceExpiry;
import com.yris.cowatch.presence.service.HostDelegationHandler;
import com.yris.cowatch.presence.service.StaleGrace;
import java.time.Instant;
import java.util.Deque;
import java.util.List;
import java.util.concurrent.ConcurrentLinkedDeque;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Function;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

/** 접속 상태 통합 테스트의 대역 — 옮기는 시계, 방 이벤트 캡처, 줄 세운 결과를 돌려주는 두 처리기. 테스트마다 {@code reset}으로 되돌린다. */
@TestConfiguration(proxyBeanMethods = false)
public class PresenceProbes {

  /** 기준 시각 — 1,790,000,000,000 epoch ms. */
  public static final long T = 1_790_000_000_000L;

  /**
   * 캡처한 방 이벤트 하나.
   *
   * @param roomId 방
   * @param domain 도메인
   * @param type 이벤트 이름
   * @param payload 본문
   */
  public record Published(String roomId, String domain, String type, Object payload) {}

  /** 방 이벤트 캡처 — 기본은 적기만 하고, 켜면 예외를 던진다. */
  public static class CapturingRoomEventBus implements RoomEventBus {

    public final List<Published> published = new CopyOnWriteArrayList<>();
    public volatile boolean failing;

    @Override
    public void publish(String roomId, String domain, String type, Object payload) {
      if (failing) {
        throw new IllegalStateException("bus down");
      }
      published.add(new Published(roomId, domain, type, payload));
    }

    /** 그 type의 캡처만. */
    public List<Published> ofType(String type) {
      return published.stream().filter(p -> p.type().equals(type)).toList();
    }

    public void reset() {
      published.clear();
      failing = false;
    }
  }

  /** 위임 처리기 대역 — 부른 것을 적고, 줄 세운 결과(없으면 기본 결과)를 돌려준다. 어긋난 유예는 적고, 넘길 곳이 있으면 넘긴다. */
  public static class ScriptedDelegationHandler implements HostDelegationHandler {

    public final List<GraceExpiry> calls = new CopyOnWriteArrayList<>();
    public final List<StaleGrace> staleCalls = new CopyOnWriteArrayList<>();
    public volatile HostDelegationHandler staleTarget;
    public final Deque<Function<GraceExpiry, DelegationOutcome>> next =
        new ConcurrentLinkedDeque<>();
    public volatile DelegationOutcome fallback = DelegationOutcome.RETRY;

    @Override
    public DelegationOutcome onGraceExpired(GraceExpiry expiry) {
      calls.add(expiry);
      Function<GraceExpiry, DelegationOutcome> step = next.poll();
      return step == null ? fallback : step.apply(expiry);
    }

    @Override
    public void onStaleGrace(StaleGrace stale) {
      staleCalls.add(stale);
      HostDelegationHandler target = staleTarget;
      if (target != null) {
        target.onStaleGrace(stale);
      }
    }

    public void reset() {
      calls.clear();
      staleCalls.clear();
      next.clear();
      fallback = DelegationOutcome.RETRY;
      staleTarget = null;
    }
  }

  /** 빈 방 처리기 대역 — 부른 것을 적고, 줄 세운 결과를 돌려준다. 줄이 비면 넘길 처리기(실제 빈 방 처리기 등)가 있으면 그것에, 없으면 기본 결과를 돌려준다. */
  public static class ScriptedEmptyRoomHandler implements EmptyRoomHandler {

    public final List<String> calls = new CopyOnWriteArrayList<>();
    public final Deque<Function<String, EmptyRoomOutcome>> next = new ConcurrentLinkedDeque<>();
    public volatile EmptyRoomOutcome fallback = EmptyRoomOutcome.RETRY;
    public volatile EmptyRoomHandler delegate;

    @Override
    public EmptyRoomOutcome onEmptyExpired(String roomId) {
      calls.add(roomId);
      Function<String, EmptyRoomOutcome> step = next.poll();
      if (step != null) {
        return step.apply(roomId);
      }
      EmptyRoomHandler target = delegate;
      return target == null ? fallback : target.onEmptyExpired(roomId);
    }

    public void reset() {
      calls.clear();
      next.clear();
      fallback = EmptyRoomOutcome.RETRY;
      delegate = null;
    }
  }

  @Bean
  @Primary
  MutableClock mutableClock() {
    return new MutableClock(Instant.ofEpochMilli(T));
  }

  @Bean
  @Primary
  CapturingRoomEventBus capturingRoomEventBus() {
    return new CapturingRoomEventBus();
  }

  @Bean
  @Primary
  ScriptedDelegationHandler scriptedDelegationHandler() {
    return new ScriptedDelegationHandler();
  }

  @Bean
  @Primary
  ScriptedEmptyRoomHandler scriptedEmptyRoomHandler() {
    return new ScriptedEmptyRoomHandler();
  }
}
