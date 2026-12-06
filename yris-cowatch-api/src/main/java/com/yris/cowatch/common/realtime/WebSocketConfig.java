package com.yris.cowatch.common.realtime;

import com.yris.cowatch.common.web.WebConfig;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.util.List;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.tomcat.TomcatContextCustomizer;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.OrderUtils;
import org.springframework.messaging.simp.config.ChannelRegistration;
import org.springframework.messaging.simp.config.MessageBrokerRegistry;
import org.springframework.messaging.support.ChannelInterceptor;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;
import org.springframework.web.servlet.HandlerExceptionResolver;
import org.springframework.web.socket.config.annotation.EnableWebSocketMessageBroker;
import org.springframework.web.socket.config.annotation.StompEndpointRegistry;
import org.springframework.web.socket.config.annotation.WebSocketMessageBrokerConfigurer;
import org.springframework.web.socket.config.annotation.WebSocketTransportRegistration;

/**
 * STOMP 설정 — 이 서버의 유일한 {@link WebSocketMessageBrokerConfigurer}. 모든 프로파일에서 뜬다.
 *
 * <ul>
 *   <li>{@code /ws}(SockJS 없음), Origin 허용 목록(방 REST의 CORS 목록과 별개, {@code stub}은 전부 허용). Origin 헤더
 *       없는 비브라우저 클라이언트는 통과한다 — 인증은 CONNECT다
 *   <li>{@code /v1/tier-ws} — 토큰 없는 티어표 세션의 엔드포인트. 같은 Origin 허용 목록을 쓰고 핸드셰이크에서 티어표 세션 표시를 넣는다. 두
 *       엔드포인트가 인터셉터·브로커·소켓 표를 같이 쓰므로 세션 종류는 인터셉터가 그 표시로 가른다({@link TierSessions})
 *   <li>내장 브로커 {@code /topic}·{@code /queue}, 하트비트 + 전용 스케줄러, 접두 {@code /app}·{@code /user}
 *   <li>같은 세션의 수신은 받은 순서대로, 송신도 세션별 순서대로. 브로커 채널은 실행기 없이 동기다 — 종료 방송이 송신 대기열에 들어간 뒤 구독을 지운다
 *   <li>메시지 크기 8,192바이트·송신 한도. 스프링 첫 메시지 대기는 기본 그대로 두고 CONNECT 대기는 자체 검사({@link RealtimeTimer})가
 *       맡는다
 *   <li>인터셉터 빈을 순번대로 받아 그 순서로 등록한다(스프링은 인바운드 인터셉터를 순번으로 정렬하지 않는다)
 * </ul>
 *
 * <p>채널 실행기(인바운드·송신)는 이 설정이 만들어 채널 등록에 걸고, 스프링 STOMP 설정의 실행기 빈({@code
 * clientInboundChannelExecutor}·{@code clientOutboundChannelExecutor})이 그것을 그대로 돌려준다 — 그래서 빈이며, 수명
 * 단계 0에서 일시 정지되고 빈 소멸 때 닫힌다(이 설정의 소멸도 닫는다). 실행기 빈이 있으므로 Boot 기본 작업 실행기·스케줄러 빈은 만들어지지 않는다(이 앱은
 * {@code @Async}·{@code @Scheduled}를 쓰지 않는다). 하트비트 스케줄러는 빈이 아니다 — 이 설정이 만들고 닫는다. Boot의 WebSocket
 * 설정자는 순번이 더 앞이어서, 뒤에 도는 이 설정자의 실행기가 등록에 남는다(Boot 설정자보다 앞선 순번을 주지 않는다). JSON 메시지 변환기는 건드리지 않는다 —
 * Boot가 앱 공용 JSON 매퍼 빈으로 만든다.
 */
@Configuration(proxyBeanMethods = false)
@EnableWebSocketMessageBroker
@EnableConfigurationProperties(RealtimeProperties.class)
public class WebSocketConfig implements WebSocketMessageBrokerConfigurer, DisposableBean {

  /** STOMP 메시지 크기 상한(바이트) — 컨테이너 텍스트 버퍼는 소켓 표 데코레이터가 8,192자로 맞춘다. */
  static final int MESSAGE_SIZE_LIMIT = 8192;

  /** 실시간 연결 핸드셰이크 경로 — 방 세션. */
  public static final String ROOM_PATH = "/ws";

  /** 티어표 세션 핸드셰이크 경로 — ALB 규칙 {@code /v1/*}에 이미 걸린다. */
  public static final String TIER_PATH = "/v1/tier-ws";

  /** 방 담당 인터셉터의 패키지 — 이 밖의 인터셉터는 목적지 판정 뒤에 선다. */
  private static final String REALTIME_PACKAGE = WebSocketConfig.class.getPackageName();

  private final RealtimeProperties properties;
  private final ObjectProvider<ChannelInterceptor> interceptors;
  private final SocketTable sockets;
  private final HandshakeInfoInterceptor handshake;
  private final StompFrameGuard frameGuard;
  private final ThreadPoolTaskScheduler heartbeatScheduler;
  private final ThreadPoolTaskExecutor inbound;
  private final ThreadPoolTaskExecutor outbound;

  public WebSocketConfig(
      RealtimeProperties properties,
      ObjectProvider<ChannelInterceptor> interceptors,
      SocketTable sockets,
      HandshakeInfoInterceptor handshake,
      StompFrameGuard frameGuard) {
    this.properties = properties;
    this.interceptors = interceptors;
    this.sockets = sockets;
    this.handshake = handshake;
    this.frameGuard = frameGuard;
    this.heartbeatScheduler = new ThreadPoolTaskScheduler();
    heartbeatScheduler.setPoolSize(1);
    heartbeatScheduler.setThreadNamePrefix("realtime-heartbeat-");
    heartbeatScheduler.setDaemon(true);
    heartbeatScheduler.initialize();
    this.inbound = channelExecutor("realtime-inbound-", properties.inboundThreads());
    this.outbound = channelExecutor("realtime-outbound-", properties.outboundThreads());
  }

  private static ThreadPoolTaskExecutor channelExecutor(String prefix, int threads) {
    ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
    executor.setCorePoolSize(threads);
    executor.setMaxPoolSize(threads);
    executor.setAllowCoreThreadTimeOut(true);
    executor.setKeepAliveSeconds(60);
    executor.setThreadNamePrefix(prefix);
    executor.setDaemon(true);
    executor.initialize();
    return executor;
  }

  @Override
  public void registerStompEndpoints(StompEndpointRegistry registry) {
    String[] origins = properties.allowedOrigins().toArray(String[]::new);
    registry.addEndpoint(ROOM_PATH).setAllowedOriginPatterns(origins).addInterceptors(handshake);
    registry
        .addEndpoint(TIER_PATH)
        .setAllowedOriginPatterns(origins)
        .addInterceptors(handshake, TierSessions.MARKER);
    registry.setPreserveReceiveOrder(true);
  }

  @Override
  public void configureMessageBroker(MessageBrokerRegistry registry) {
    long heartbeat = properties.heartbeat();
    registry
        .enableSimpleBroker("/topic", "/queue")
        .setHeartbeatValue(new long[] {heartbeat, heartbeat})
        .setTaskScheduler(heartbeatScheduler);
    registry.setApplicationDestinationPrefixes("/app");
    registry.setUserDestinationPrefix("/user");
    registry.setPreservePublishOrder(true);
  }

  @Override
  public void configureWebSocketTransport(WebSocketTransportRegistration registration) {
    registration
        .setMessageSizeLimit(MESSAGE_SIZE_LIMIT)
        .setSendTimeLimit((int) properties.sendTimeLimit().toMillis())
        .setSendBufferSizeLimit((int) properties.sendBufferLimit().toBytes())
        .addDecoratorFactory(sockets::decorate)
        .addDecoratorFactory(frameGuard::decorate);
  }

  @Override
  public void configureClientInboundChannel(ChannelRegistration registration) {
    List<ChannelInterceptor> ordered = interceptors.orderedStream().toList();
    checkSlots(ordered);
    registration.executor(inbound).interceptors(ordered.toArray(ChannelInterceptor[]::new));
  }

  /**
   * 이 패키지 밖 인터셉터가 방 담당 셋의 자리를 쓰면 기동을 멈춘다 — 실제 등록 순서(정렬된 목록)에서 목적지 판정보다 앞이면 실패다. 클래스의 순번만 읽으면
   * {@code @Bean} 메서드에 붙인 {@code @Order}나 프록시로 감싼 인터셉터가 검사를 빠져나가는데, 등록 순서는 그것까지 반영한다.
   */
  static void checkSlots(List<ChannelInterceptor> ordered) {
    int access = -1;
    for (int i = 0; i < ordered.size(); i++) {
      if (ordered.get(i) instanceof RoomAccessInterceptor) {
        access = i;
        break;
      }
    }
    for (int i = 0; i < ordered.size(); i++) {
      ChannelInterceptor interceptor = ordered.get(i);
      if (inRealtimePackage(interceptor)) {
        continue;
      }
      checkOrder(interceptor);
      if (i < access) {
        throw new IllegalStateException(
            "채널 인터셉터 "
                + interceptor.getClass().getName()
                + "가 등록 순서에서 목적지 판정 인터셉터 앞에 섭니다 — @Bean 메서드의 @Order를 포함해 "
                + InterceptorOrder.ACCESS
                + "보다 큰 순번을 쓰세요");
      }
    }
  }

  private static boolean inRealtimePackage(ChannelInterceptor interceptor) {
    return interceptor.getClass().getPackageName().equals(REALTIME_PACKAGE);
  }

  /** 이 패키지 밖 인터셉터가 목적지 판정 이하 순번을 클래스에 달았으면 기동을 멈춘다 — 같은 순번이라 등록 순서로는 뒤에 설 수 있는 경우를 막는다. */
  static void checkOrder(ChannelInterceptor interceptor) {
    Integer order = orderOf(interceptor);
    if (!inRealtimePackage(interceptor) && order != null && order <= InterceptorOrder.ACCESS) {
      throw new IllegalStateException(
          "채널 인터셉터 "
              + interceptor.getClass().getName()
              + "의 순번 "
              + order
              + "은 "
              + InterceptorOrder.ACCESS
              + " 이하라 방 담당 인터셉터 앞에 섭니다 — "
              + InterceptorOrder.ACCESS
              + "보다 큰 순번을 쓰세요");
    }
  }

  private static Integer orderOf(Object interceptor) {
    if (interceptor instanceof Ordered ordered) {
      return ordered.getOrder();
    }
    return OrderUtils.getOrder(interceptor.getClass());
  }

  @Override
  public void configureClientOutboundChannel(ChannelRegistration registration) {
    registration.executor(outbound).interceptors(new EndedSessionHeartbeatFilter(sockets));
  }

  /**
   * REST 동시 처리 상한 필터 — CORS 바로 뒤, 연결 상한·인증 필터 앞. CORS보다 앞에 서면 교차 출처 웹이 503 응답을 CORS 헤더 없이 받아 상태도
   * 본문도 읽지 못한다. 사전 요청({@code OPTIONS})은 CORS 필터가 답하고 끝내므로 여기까지 오지 않는다.
   *
   * @param errors 공통 오류 처리기로 이어지는 MVC 예외 해석기 — 거절 응답을 다른 오류 응답과 같은 모양으로 쓴다
   */
  @Bean
  public FilterRegistrationBean<RestConcurrencyLimitFilter> restConcurrencyLimitFilterRegistration(
      @Qualifier("handlerExceptionResolver") HandlerExceptionResolver errors,
      MeterRegistry meters,
      Clock clock) {
    FilterRegistrationBean<RestConcurrencyLimitFilter> registration =
        new FilterRegistrationBean<>(
            new RestConcurrencyLimitFilter(properties.restMaxConcurrent(), errors, meters, clock));
    registration.addUrlPatterns("/*");
    registration.setOrder(WebConfig.CORS_FILTER_ORDER + 5);
    return registration;
  }

  /** 응답 뒤 남은 요청 본문을 Tomcat이 기다려 읽지 않게 하는 밸브 — 본문을 덜 보낸 요청이 REST 상한을 비켜 요청 스레드를 붙잡지 못하게 한다. */
  @Bean
  public TomcatContextCustomizer unreadBodyValveCustomizer() {
    return context -> context.getPipeline().addValve(new UnreadBodyValve());
  }

  /**
   * 태스크 연결 상한 필터 — CORS·REST 상한 필터 뒤, 인증 필터 앞. 두 핸드셰이크 경로는 CORS 필터 대상이 아니다(Origin 판정은 핸드셰이크 허용 목록
   * 하나). 상한은 두 엔드포인트의 소켓을 합쳐 센다.
   */
  @Bean
  public FilterRegistrationBean<ConnectionLimitFilter> connectionLimitFilterRegistration(
      RealtimeMetrics metrics) {
    FilterRegistrationBean<ConnectionLimitFilter> registration =
        new FilterRegistrationBean<>(
            new ConnectionLimitFilter(sockets, metrics, properties.maxConnections()));
    registration.addUrlPatterns(ConnectionLimitFilter.PATHS.toArray(String[]::new));
    registration.setOrder(WebConfig.CORS_FILTER_ORDER + 10);
    return registration;
  }

  @Override
  public void destroy() {
    inbound.shutdown();
    outbound.shutdown();
    heartbeatScheduler.shutdown();
  }
}
