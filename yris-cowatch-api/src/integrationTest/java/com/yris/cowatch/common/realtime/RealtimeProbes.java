package com.yris.cowatch.common.realtime;

import com.yris.cowatch.chat.service.ChatFrameBatcher;
import com.yris.cowatch.common.event.ChatDelivery;
import com.yris.cowatch.common.event.ControlPublisher;
import com.yris.cowatch.common.event.LocalControlPublisher;
import com.yris.cowatch.common.event.RoomEndedEnvelope;
import com.yris.cowatch.common.room.RoomAccess;
import com.yris.cowatch.common.room.RoomAudit;
import com.yris.cowatch.common.room.RoomAuditResult;
import com.yris.cowatch.common.room.RoomSnapshot;
import com.yris.cowatch.room.service.RoomAccessImpl;
import com.yris.cowatch.room.service.RoomAuditImpl;
import java.security.Principal;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedDeque;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.function.Supplier;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.support.BeanDefinitionRegistryPostProcessor;
import org.springframework.boot.test.context.TestComponent;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.core.Ordered;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.MessageHandler;
import org.springframework.messaging.MessageHeaders;
import org.springframework.messaging.handler.annotation.DestinationVariable;
import org.springframework.messaging.handler.annotation.Header;
import org.springframework.messaging.handler.annotation.MessageMapping;
import org.springframework.messaging.handler.annotation.Payload;
import org.springframework.messaging.simp.SimpMessageHeaderAccessor;
import org.springframework.messaging.simp.SimpMessageType;
import org.springframework.messaging.simp.annotation.support.SimpAnnotationMethodMessageHandler;
import org.springframework.messaging.simp.broker.AbstractBrokerMessageHandler;
import org.springframework.messaging.simp.broker.SimpleBrokerMessageHandler;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.ChannelInterceptor;
import org.springframework.messaging.support.ExecutorChannelInterceptor;
import org.springframework.stereotype.Controller;
import tools.jackson.databind.JsonNode;

/**
 * 실시간 통합 테스트의 관측·주입 자리 — 모두 기본은 실제 구현을 그대로 부르고, 테스트가 필요할 때만 실패·지연·기록을 켠다. 한 컨텍스트를 여러 테스트가 나눠 쓰도록
 * {@link #reset()}로 되돌린다.
 */
@TestConfiguration(proxyBeanMethods = false)
class RealtimeProbes {

  /** 테스트 핸들러에 닿은 SEND 하나. */
  record Arrival(
      String roomId,
      String user,
      String xClient,
      String clientIp,
      String userAgent,
      String requestId,
      long nanos,
      String thread,
      JsonNode body,
      Map<String, Object> attributes) {}

  /**
   * 타입이 있는 본문 — 문자열 칸 하나·정수 칸 하나.
   *
   * @param text 문자열 칸
   * @param n 정수 칸
   */
  record TypedBody(String text, Long n) {}

  /** 동기화 조작 핸들러의 빈 이름 — 아래 탐침과 같은 목적지를 잡는다. */
  static final String SYNC_STOMP_CONTROLLER = "syncStompController";

  /**
   * 이 설정을 가져온 컨텍스트에서 동기화 조작 핸들러를 걷는다 — 탐침과 매핑이 겹치면 스프링이 모호한 매핑으로 컨텍스트를 띄우지 않는다. 탐침이 보는 것은 「방 담당
   * 인터셉터를 지나 핸들러에 닿은 SEND」라 동기화 조작의 판정이 끼면 안 된다.
   */
  @Bean
  static BeanDefinitionRegistryPostProcessor withoutSyncStompController() {
    return registry -> {
      if (registry.containsBeanDefinition(SYNC_STOMP_CONTROLLER)) {
        registry.removeBeanDefinition(SYNC_STOMP_CONTROLLER);
      }
    };
  }

  /**
   * 동기화 목적지의 테스트 핸들러 — 채팅 목적지는 채팅 핸들러가 이미 잡고 있어 겹치면 스프링이 모호한 매핑으로 거부한다. 동기화 조작 핸들러는 위 후처리기가 걷는다. 이
   * 설정을 가져온 컨텍스트에만 멤버 클래스로 올라간다(테스트 컴포넌트라 앱의 컴포넌트 스캔은 건너뛴다).
   */
  @Controller
  @TestComponent
  static class ProbeController {

    final List<Arrival> arrivals = new CopyOnWriteArrayList<>();
    final List<TypedBody> typed = new CopyOnWriteArrayList<>();

    @MessageMapping("/rooms/{roomId}/sync")
    void sync(
        @DestinationVariable String roomId,
        Principal user,
        @Header("simpSessionAttributes") Map<String, Object> attributes,
        @Header(value = "x-request-id", required = false) String requestId,
        @Payload(required = false) JsonNode body) {
      ConnectionInfo info = ConnectionInfo.from(attributes);
      arrivals.add(
          new Arrival(
              roomId,
              user == null ? null : user.getName(),
              info.xClient(),
              info.clientIp(),
              info.userAgent(),
              requestId,
              System.nanoTime(),
              Thread.currentThread().getName(),
              body,
              attributes == null ? Map.of() : Map.copyOf(attributes)));
    }

    /** 예약 목적지에 둔 타입 있는 본문 핸들러 — 변환에서 떨어진 SEND는 여기 닿지 않는다. */
    @MessageMapping("/rooms/{roomId}/room")
    void room(@DestinationVariable String roomId, @Payload TypedBody body) {
      typed.add(body);
    }
  }

  /** 훅 기록 — 호출마다 한 줄. 구독 훅에 한 번씩 쓸 동작을 줄 세울 수 있다. */
  static class RecordingLifecycle implements SessionLifecycleListener {

    final List<String> calls = new CopyOnWriteArrayList<>();
    final List<String> releaseThreads = new CopyOnWriteArrayList<>();
    final Deque<Runnable> onSubscribed = new ConcurrentLinkedDeque<>();
    volatile Runnable onReleased;
    volatile Runnable onDisconnected;

    @Override
    public void onRoomSubscribed(String connectionId, UUID userId, String roomId) {
      calls.add("subscribed " + connectionId + " " + roomId);
      Runnable next = onSubscribed.poll();
      if (next != null) {
        next.run();
      }
    }

    @Override
    public void onRoomReleased(String connectionId, UUID userId, String roomId) {
      calls.add("released " + connectionId + " " + roomId);
      releaseThreads.add(Thread.currentThread().getName());
      if (onReleased != null) {
        onReleased.run();
      }
    }

    @Override
    public void onDisconnected(String connectionId, UUID userId, Set<String> roomIds) {
      calls.add("disconnected " + connectionId + " " + roomIds);
      if (onDisconnected != null) {
        onDisconnected.run();
      }
    }

    long count(String prefix) {
      return calls.stream().filter(c -> c.startsWith(prefix)).count();
    }

    void reset() {
      calls.clear();
      releaseThreads.clear();
      onSubscribed.clear();
      onReleased = null;
      onDisconnected = null;
    }
  }

  /** 바인딩 — 늘 확인이 기본, 묶기(예외 없이 끝난 것만)·풀기를 방마다 센다. */
  static class CountingBinding implements RoomBinding {

    final Map<String, AtomicInteger> acquired = new ConcurrentHashMap<>();
    final Map<String, AtomicInteger> released = new ConcurrentHashMap<>();
    final Deque<Supplier<BindStatus>> onAcquire = new ConcurrentLinkedDeque<>();

    @Override
    public BindStatus acquire(String roomId) {
      Supplier<BindStatus> next = onAcquire.poll();
      BindStatus status = next == null ? BindStatus.CONFIRMED : next.get();
      acquired.computeIfAbsent(roomId, r -> new AtomicInteger()).incrementAndGet();
      return status;
    }

    @Override
    public void release(String roomId) {
      released.computeIfAbsent(roomId, r -> new AtomicInteger()).incrementAndGet();
    }

    int acquired(String roomId) {
      AtomicInteger count = acquired.get(roomId);
      return count == null ? 0 : count.get();
    }

    int released(String roomId) {
      AtomicInteger count = released.get(roomId);
      return count == null ? 0 : count.get();
    }

    void reset() {
      acquired.clear();
      released.clear();
      onAcquire.clear();
    }
  }

  /** 방 접근 — 참여 검사 앞에 한 번씩 쓸 동작(실패·지연·강퇴 주입)을 줄 세우고, 부른 스레드를 적는다. */
  static class FaultyRoomAccess implements RoomAccess {

    final RoomAccess delegate;
    final Deque<Consumer<String>> beforeRequireMember = new ConcurrentLinkedDeque<>();
    final List<String> threads = new CopyOnWriteArrayList<>();
    final AtomicInteger requireMemberCalls = new AtomicInteger();
    final AtomicInteger running = new AtomicInteger();
    final AtomicInteger maxRunning = new AtomicInteger();
    final AtomicInteger retryRunning = new AtomicInteger();
    final AtomicInteger maxRetryRunning = new AtomicInteger();

    /** 켜 두면 줄 선 동작 뒤에 매번 이 예외를 던진다 — 저장소 장애가 이어지는 상황. */
    volatile Supplier<RuntimeException> alwaysFail;

    FaultyRoomAccess(RoomAccess delegate) {
      this.delegate = delegate;
    }

    @Override
    public Optional<RoomSnapshot> find(String roomId) {
      return delegate.find(roomId);
    }

    @Override
    public boolean isMember(String roomId, UUID userId) {
      return delegate.isMember(roomId, userId);
    }

    @Override
    public boolean isHost(String roomId, UUID userId) {
      return delegate.isHost(roomId, userId);
    }

    @Override
    public long hostVersion(String roomId) {
      return delegate.hostVersion(roomId);
    }

    @Override
    public void requireMember(String roomId, UUID userId) {
      requireMemberCalls.incrementAndGet();
      threads.add(Thread.currentThread().getName());
      maxRunning.accumulateAndGet(running.incrementAndGet(), Math::max);
      boolean retry = Thread.currentThread().getName().startsWith("realtime-subscribe-retry-");
      if (retry) {
        maxRetryRunning.accumulateAndGet(retryRunning.incrementAndGet(), Math::max);
      }
      try {
        Consumer<String> next = beforeRequireMember.poll();
        if (next != null) {
          next.accept(roomId);
        }
        Supplier<RuntimeException> failure = alwaysFail;
        if (failure != null) {
          throw failure.get();
        }
        delegate.requireMember(roomId, userId);
      } finally {
        running.decrementAndGet();
        if (retry) {
          retryRunning.decrementAndGet();
        }
      }
    }

    @Override
    public void requireHost(String roomId, UUID userId) {
      delegate.requireHost(roomId, userId);
    }

    @Override
    public void requireHost(String roomId, UUID userId, long expectedHostVersion) {
      delegate.requireHost(roomId, userId, expectedHostVersion);
    }

    void reset() {
      beforeRequireMember.clear();
      threads.clear();
      requireMemberCalls.set(0);
      running.set(0);
      maxRunning.set(0);
      retryRunning.set(0);
      maxRetryRunning.set(0);
      alwaysFail = null;
    }
  }

  /** 감사 대조 — 방마다 실패·지연을 걸 수 있다. */
  static class FaultyRoomAudit implements RoomAudit {

    final RoomAudit delegate;
    final Map<String, Supplier<RuntimeException>> failures = new ConcurrentHashMap<>();
    volatile Runnable beforeEach;
    final AtomicInteger calls = new AtomicInteger();
    final AtomicInteger running = new AtomicInteger();
    final AtomicInteger maxRunning = new AtomicInteger();

    FaultyRoomAudit(RoomAudit delegate) {
      this.delegate = delegate;
    }

    @Override
    public RoomAuditResult check(String roomId, Set<UUID> userIds) {
      calls.incrementAndGet();
      maxRunning.accumulateAndGet(running.incrementAndGet(), Math::max);
      try {
        if (beforeEach != null) {
          beforeEach.run();
        }
        Supplier<RuntimeException> failure = failures.get(roomId);
        if (failure != null) {
          throw failure.get();
        }
        return delegate.check(roomId, userIds);
      } finally {
        running.decrementAndGet();
      }
    }

    void reset() {
      failures.clear();
      beforeEach = null;
      calls.set(0);
      running.set(0);
      maxRunning.set(0);
    }
  }

  /** 제어 발행 — 기본은 로컬 집행, 테스트가 버리기·던지기로 바꾼다. */
  static class SwitchableControlPublisher implements ControlPublisher {

    enum Mode {
      LOCAL,
      DROP,
      FAIL
    }

    final LocalControlPublisher delegate;
    volatile Mode mode = Mode.LOCAL;
    final List<String> published = new ArrayList<>();

    SwitchableControlPublisher(LocalControlPublisher delegate) {
      this.delegate = delegate;
    }

    @Override
    public void publishRevoke(String roomId, UUID userId) {
      published.add("revoke " + roomId + " " + userId);
      switch (mode) {
        case LOCAL -> delegate.publishRevoke(roomId, userId);
        case DROP -> {}
        case FAIL -> throw new IllegalStateException("broker unavailable");
      }
    }

    @Override
    public void publishEnd(String roomId, RoomEndedEnvelope envelope) {
      published.add("end " + roomId);
      switch (mode) {
        case LOCAL -> delegate.publishEnd(roomId, envelope);
        case DROP -> {}
        case FAIL -> throw new IllegalStateException("broker unavailable");
      }
    }

    void reset() {
      mode = Mode.LOCAL;
      published.clear();
    }
  }

  /**
   * 목적지 판정 뒤(순번 300) — 줄 세운 동작을 조건에 맞는 첫 프레임에 한 번 쓴다. 방 담당 셋을 통과한 프레임이 단순 브로커에 닿기 전 순간을 만든다.
   *
   * <p>방 담당 패키지 안이라 기동 검사에 걸리지 않는다.
   */
  static class AfterAccessHook implements ChannelInterceptor, Ordered {

    /**
     * 줄 선 동작 하나.
     *
     * @param when 이 프레임에 쓸지
     * @param action 쓸 동작
     */
    record Step(Predicate<Message<?>> when, Runnable action) {}

    final Deque<Step> steps = new ConcurrentLinkedDeque<>();

    @Override
    public int getOrder() {
      return 300;
    }

    @Override
    public Message<?> preSend(Message<?> message, MessageChannel channel) {
      for (Step step : steps) {
        if (step.when().test(message) && steps.remove(step)) {
          step.action().run();
          break;
        }
      }
      return message;
    }

    /** 그 목적지로 가는 SUBSCRIBE 첫 번째에 동작을 건다. */
    void onSubscribe(String destination, Runnable action) {
      steps.add(
          new Step(
              message ->
                  SimpMessageHeaderAccessor.getMessageType(message.getHeaders())
                          == SimpMessageType.SUBSCRIBE
                      && destination.equals(
                          SimpMessageHeaderAccessor.getDestination(message.getHeaders())),
              action));
    }

    /** 재투입 표시가 붙은 그 목적지 SUBSCRIBE 첫 번째에 동작을 건다. */
    void onRetriedSubscribe(String destination, Runnable action) {
      steps.add(
          new Step(
              message ->
                  message.getHeaders().get(SubscribeRetries.TOKEN) != null
                      && destination.equals(
                          SimpMessageHeaderAccessor.getDestination(message.getHeaders())),
              action));
    }

    void reset() {
      steps.clear();
    }
  }

  /**
   * 처리 단계(순번 400, 목적지 판정 뒤) — 단순 브로커 SUBSCRIBE 처리 직전에 한 번 쓸 동작을 걸거나, 요청 id가 맞는 전송 처리를 풀어 줄 때까지
   * 붙잡는다.
   *
   * <p>단순 브로커 동작은 목적지 판정 인터셉터가 연결 잠금을 잡은 뒤·등록 전에 돈다 — 방송과 등록 확인의 순서를 강제하는 데 쓴다.
   */
  static class BrokerStageHook implements ExecutorChannelInterceptor, Ordered {

    private volatile String brokerSubscribeDestination;
    private volatile Runnable brokerSubscribeAction;
    private volatile String heldRequestId;
    private volatile CountDownLatch held = new CountDownLatch(1);
    private volatile CountDownLatch release = new CountDownLatch(1);

    @Override
    public int getOrder() {
      return 400;
    }

    @Override
    public Message<?> beforeHandle(
        Message<?> message, MessageChannel channel, MessageHandler handler) {
      MessageHeaders headers = message.getHeaders();
      if (handler instanceof SimpleBrokerMessageHandler
          && SimpMessageHeaderAccessor.getMessageType(headers) == SimpMessageType.SUBSCRIBE) {
        String destination = SimpMessageHeaderAccessor.getDestination(headers);
        Runnable action = brokerSubscribeAction;
        if (action != null
            && destination != null
            && destination.equals(brokerSubscribeDestination)) {
          brokerSubscribeAction = null;
          action.run();
        }
      }
      String requestId = StompHeaderAccessor.wrap(message).getFirstNativeHeader("x-request-id");
      if (handler instanceof SimpAnnotationMethodMessageHandler
          && requestId != null
          && requestId.equals(heldRequestId)) {
        held.countDown();
        try {
          release.await(10, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
          Thread.currentThread().interrupt();
        }
      }
      return message;
    }

    /** 그 목적지의 단순 브로커 SUBSCRIBE 처리 직전(연결 잠금 안·등록 전)에 한 번 쓴다. */
    void onBrokerSubscribe(String destination, Runnable action) {
      brokerSubscribeDestination = destination;
      brokerSubscribeAction = action;
    }

    /** 그 요청 id의 전송 처리를 {@link #release()}까지 붙잡는다. */
    void hold(String requestId) {
      held = new CountDownLatch(1);
      release = new CountDownLatch(1);
      heldRequestId = requestId;
    }

    /** 붙잡은 전송 처리가 시작될 때까지 기다린다. */
    boolean awaitHeld() throws InterruptedException {
      return held.await(5, TimeUnit.SECONDS);
    }

    void release() {
      release.countDown();
    }

    void reset() {
      brokerSubscribeAction = null;
      brokerSubscribeDestination = null;
      heldRequestId = null;
      release.countDown();
    }
  }

  /** 단순 브로커 해지 — 해지 직전에 한 번 쓸 동작을 걸 수 있다. */
  static class DelayedBrokerSubscriptions extends SimpleBrokerSubscriptions {

    volatile Runnable beforeUnregister;

    DelayedBrokerSubscriptions(ObjectProvider<AbstractBrokerMessageHandler> broker) {
      super(broker);
    }

    @Override
    public void unregister(String sessionId, String subscriptionId) {
      Runnable next = beforeUnregister;
      if (next != null) {
        beforeUnregister = null;
        next.run();
      }
      super.unregister(sessionId, subscriptionId);
    }

    void reset() {
      beforeUnregister = null;
    }
  }

  /** 채팅 전달 — 기본은 채팅 구현(묶음)에 그대로 넘기고, 테스트가 적기·던지기로 바꾼다. */
  static class SwitchableChatDelivery implements ChatDelivery {

    enum Mode {
      DELEGATE,
      RECORD,
      FAIL
    }

    final ChatDelivery delegate;
    volatile Mode mode = Mode.DELEGATE;
    final List<JsonNode> recorded = new CopyOnWriteArrayList<>();

    SwitchableChatDelivery(ChatDelivery delegate) {
      this.delegate = delegate;
    }

    @Override
    public void deliver(String roomId, JsonNode element) {
      switch (mode) {
        case DELEGATE -> delegate.deliver(roomId, element);
        case RECORD -> recorded.add(element);
        case FAIL -> throw new IllegalStateException("chat delivery broken");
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
    }
  }

  @Bean
  @Primary
  RecordingLifecycle recordingLifecycle() {
    return new RecordingLifecycle();
  }

  @Bean
  @Primary
  CountingBinding countingBinding() {
    return new CountingBinding();
  }

  @Bean
  @Primary
  FaultyRoomAccess faultyRoomAccess(RoomAccessImpl delegate) {
    return new FaultyRoomAccess(delegate);
  }

  @Bean
  @Primary
  FaultyRoomAudit faultyRoomAudit(RoomAuditImpl delegate) {
    return new FaultyRoomAudit(delegate);
  }

  @Bean
  @Primary
  SwitchableControlPublisher switchableControlPublisher(LocalControlPublisher delegate) {
    return new SwitchableControlPublisher(delegate);
  }

  @Bean
  AfterAccessHook afterAccessHook() {
    return new AfterAccessHook();
  }

  @Bean
  BrokerStageHook brokerStageHook() {
    return new BrokerStageHook();
  }

  @Bean
  @Primary
  DelayedBrokerSubscriptions delayedBrokerSubscriptions(
      @Qualifier("simpleBrokerMessageHandler")
          ObjectProvider<AbstractBrokerMessageHandler> broker) {
    return new DelayedBrokerSubscriptions(broker);
  }

  @Bean
  @Primary
  SwitchableChatDelivery switchableChatDelivery(ChatFrameBatcher delegate) {
    return new SwitchableChatDelivery(delegate);
  }
}
