package com.yris.cowatch.common.realtime;

import com.yris.cowatch.chat.service.ChatFrameBatcher;
import com.yris.cowatch.common.event.ChatDelivery;
import com.yris.cowatch.common.event.RoomEndedEnvelope;
import com.yris.cowatch.common.event.rabbit.BridgeTopology;
import com.yris.cowatch.common.event.rabbit.RoomBindingChannel;
import com.yris.cowatch.common.room.RoomAccess;
import com.yris.cowatch.common.room.RoomAudit;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import org.springframework.amqp.core.AmqpAdmin;
import org.springframework.amqp.rabbit.connection.ConnectionFactory;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Lazy;
import org.springframework.context.annotation.Primary;
import tools.jackson.databind.JsonNode;

/**
 * 브리지 통합 테스트의 관측·주입 자리 — 기본은 실제 구현을 그대로 부르고, 테스트가 필요할 때만 지연·기록을 켠다.
 *
 * <p>브로커 호출을 붙잡는 자리는 방 바인딩 하나다(한 방의 바인드만 늦추려면 브로커나 프록시로는 가를 수 없다). 그 밖의 장애는 브로커와 프록시에 건다.
 */
@TestConfiguration(proxyBeanMethods = false)
class BridgeProbes {

  /** 방 바인딩의 브로커 호출 — 호출을 세고, 방마다 부르기 직전에 쓸 동작(지연)을 걸 수 있다. */
  static class HookedBindingChannel extends RoomBindingChannel {

    final List<String> calls = new CopyOnWriteArrayList<>();
    final Map<String, Consumer<String>> beforeBind = new ConcurrentHashMap<>();

    /** 브로커가 바인드를 확인하고 돌아온 때(단조 시계). */
    final List<Long> boundNanos = new CopyOnWriteArrayList<>();

    HookedBindingChannel(
        ConnectionFactory connectionFactory, BridgeTopology topology, AmqpAdmin admin) {
      super(connectionFactory, topology, admin);
    }

    @Override
    public void bind(String roomId) {
      calls.add("bind " + roomId);
      Consumer<String> hook = beforeBind.get(roomId);
      if (hook != null) {
        hook.accept(roomId);
      }
      super.bind(roomId);
      boundNanos.add(System.nanoTime());
    }

    @Override
    public void unbind(String roomId) {
      calls.add("unbind " + roomId);
      super.unbind(roomId);
    }

    long binds(String roomId) {
      return calls.stream().filter(("bind " + roomId)::equals).count();
    }

    long unbinds(String roomId) {
      return calls.stream().filter(("unbind " + roomId)::equals).count();
    }

    void reset() {
      calls.clear();
      boundNanos.clear();
      beforeBind.clear();
    }
  }

  /** 로컬 세션 감사 — 즉시 실행이 불린 횟수와 때를 적는다. */
  static class CountingAudit extends LocalSessionAudit {

    final AtomicInteger runNowCalls = new AtomicInteger();
    final List<Long> runNowNanos = new CopyOnWriteArrayList<>();

    CountingAudit(
        LocalSessionRegistry registry,
        RoomAudit audit,
        RoomAccess rooms,
        RoomDetacher detacher,
        RoomNotices notices,
        RealtimeMetrics metrics,
        RealtimeProperties properties) {
      super(registry, audit, rooms, detacher, notices, metrics, properties);
    }

    @Override
    public void runNow() {
      runNowCalls.incrementAndGet();
      runNowNanos.add(System.nanoTime());
      super.runNow();
    }
  }

  /** 채팅 전달 — 기본은 채팅 구현(묶음)에 그대로 넘기고, 테스트가 적기·늦추기로 바꾼다. */
  static class ProbedChatDelivery implements ChatDelivery {

    enum Mode {
      DELEGATE,
      RECORD,
      SLOW,
      VERY_SLOW
    }

    /**
     * 받은 원소 하나.
     *
     * @param roomId 방
     * @param element 원소
     */
    record Delivered(String roomId, JsonNode element) {}

    final ChatDelivery delegate;
    volatile Mode mode = Mode.DELEGATE;
    final List<Delivered> recorded = new CopyOnWriteArrayList<>();
    final AtomicInteger calls = new AtomicInteger();

    ProbedChatDelivery(ChatDelivery delegate) {
      this.delegate = delegate;
    }

    @Override
    public void deliver(String roomId, JsonNode element) {
      calls.incrementAndGet();
      switch (mode) {
        case DELEGATE -> delegate.deliver(roomId, element);
        case RECORD -> recorded.add(new Delivered(roomId, element));
        case SLOW -> {
          pause(1);
          recorded.add(new Delivered(roomId, element));
        }
        case VERY_SLOW -> {
          pause(5);
          recorded.add(new Delivered(roomId, element));
        }
      }
    }

    @Override
    public void flushRoom(String roomId) {
      if (mode == Mode.DELEGATE) {
        delegate.flushRoom(roomId);
      }
    }

    void reset() {
      mode = Mode.DELEGATE;
      recorded.clear();
      calls.set(0);
    }

    private static void pause(long millis) {
      try {
        Thread.sleep(millis);
      } catch (InterruptedException e) {
        Thread.currentThread().interrupt();
      }
    }
  }

  /** 제어 집행기 — 회수·종료가 불린 것을 적는다(로컬 집행과 브로커에서 받은 집행 모두 여기를 지난다). */
  static class CountingCommandHandler extends ControlCommandHandler {

    final List<String> revokes = new CopyOnWriteArrayList<>();
    final List<String> ends = new CopyOnWriteArrayList<>();
    final List<Long> revokeNanos = new CopyOnWriteArrayList<>();

    CountingCommandHandler(
        LocalSessionRegistry registry,
        RoomDetacher detacher,
        RoomNotices notices,
        ChatDelivery chatDelivery,
        RealtimeMetrics metrics) {
      super(registry, detacher, notices, chatDelivery, metrics);
    }

    @Override
    public void revoke(String roomId, UUID userId) {
      revokes.add(roomId + " " + userId);
      revokeNanos.add(System.nanoTime());
      super.revoke(roomId, userId);
    }

    @Override
    public void end(String roomId, RoomEndedEnvelope envelope) {
      ends.add(roomId + " " + envelope.eventId());
      super.end(roomId, envelope);
    }

    void reset() {
      revokes.clear();
      ends.clear();
      revokeNanos.clear();
    }
  }

  @Bean
  @Primary
  CountingCommandHandler countingCommandHandler(
      LocalSessionRegistry registry,
      RoomDetacher detacher,
      RoomNotices notices,
      @Lazy ChatDelivery chatDelivery,
      RealtimeMetrics metrics) {
    return new CountingCommandHandler(registry, detacher, notices, chatDelivery, metrics);
  }

  @Bean
  @Primary
  HookedBindingChannel hookedBindingChannel(
      ConnectionFactory connectionFactory, BridgeTopology topology, AmqpAdmin admin) {
    return new HookedBindingChannel(connectionFactory, topology, admin);
  }

  @Bean
  @Primary
  CountingAudit countingAudit(
      LocalSessionRegistry registry,
      RoomAudit audit,
      RoomAccess rooms,
      RoomDetacher detacher,
      RoomNotices notices,
      RealtimeMetrics metrics,
      RealtimeProperties properties) {
    return new CountingAudit(registry, audit, rooms, detacher, notices, metrics, properties);
  }

  @Bean
  @Primary
  ProbedChatDelivery probedChatDelivery(ChatFrameBatcher delegate) {
    return new ProbedChatDelivery(delegate);
  }
}
