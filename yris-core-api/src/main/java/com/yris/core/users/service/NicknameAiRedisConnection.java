package com.yris.core.users.service;

import io.lettuce.core.ClientOptions;
import io.lettuce.core.TimeoutOptions;
import java.time.Duration;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.connection.RedisStandaloneConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceClientConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

/**
 * 닉네임 판정이 Redis를 읽고 쓰는 전용 연결 — 제한 시간 {@link #TIMEOUT}(200ms). 기준값 읽기({@link NicknameAiThresholds})와
 * 거절 시도 한도({@link NicknameAttemptLimitSettings}·{@link NicknameAttemptLimit})가 이 연결 하나를 함께
 * 쓴다(SPEC-FDH-327-api §3.3).
 *
 * <p><b>공용 연결을 쓰지 않는 이유</b>: 공용 연결(RT 블랙리스트·레이트리밋이 쓰는 자동 구성 팩토리)의 명령 제한 시간은 설정이 없어({@code
 * spring.data.redis.timeout} 미지정) Lettuce 기본값 60초, 연결 제한 시간은 10초다. 그 값을 그대로 쓰면 Redis가 멈췄을 때 닉네임 저장이
 * 최대 1분을 문다. 공용 값을 내리면 다른 기능의 동작까지 바뀌므로, 닉네임 판정만 짧은 제한 시간을 건 연결을 따로 둔다({@link #boundedFactory}).
 *
 * <p>주소·인증·TLS·클라이언트 자원(이벤트 루프)은 자동 구성된 팩토리의 것을 그대로 가져오고, 연결·명령 제한 시간만 {@link #TIMEOUT}으로 바꾼다. 끊긴
 * 동안 들어온 명령은 재연결을 기다리지 않고 바로 거절한다. 그래서 Redis가 죽었든 멈췄든 명령 하나가 묶이는 시간은 이 값 몇 배를 넘지 않는다. 연결을 다시 맺는 동안
 * 동시에 들어온 명령은 줄을 선다(Lettuce 공유 연결). 연결은 첫 명령 때 맺는다 — 판정이 꺼진 환경에선 맺지 않는다.
 */
@Component
public class NicknameAiRedisConnection implements DisposableBean {

  /** 연결·명령 제한 시간. 같은 VPC의 Redis 왕복은 1ms 안팎이라 넉넉하고, AI 판정 제한 시간(5초)에 견주면 저장 지연에 거의 보태지 않는다. */
  static final Duration TIMEOUT = Duration.ofMillis(200);

  private final LettuceConnectionFactory factory;
  private final StringRedisTemplate template;

  @Autowired
  public NicknameAiRedisConnection(LettuceConnectionFactory sharedFactory) {
    this.factory = boundedFactory(sharedFactory);
    this.template = new StringRedisTemplate(factory);
  }

  /** 이 연결의 템플릿 — 두 부품이 같은 객체를 쓴다. */
  StringRedisTemplate template() {
    return template;
  }

  /**
   * 전용 연결 — 자동 구성된 팩토리와 같은 노드·인증·TLS·클라이언트 자원에, 제한 시간만 {@link #TIMEOUT}으로 줄인 것이다.
   *
   * <p>빈으로 올리지 않는다. {@code RedisConnectionFactory} 빈이 하나 더 생기면 Boot 자동 구성이 물러나 이 짧은 연결이 공용 연결을 대신하게
   * 된다. 그래서 이 객체가 만들고 시작하고 닫는다.
   *
   * <p>core-api의 Redis는 단일 노드(host·port)다. 클러스터·센티널 구성이면 이 복사가 엉뚱한 노드를 보게 되므로 기동에서 깨뜨린다.
   */
  static LettuceConnectionFactory boundedFactory(LettuceConnectionFactory shared) {
    if (shared.getClusterConfiguration() != null || shared.getSentinelConfiguration() != null) {
      throw new IllegalStateException("닉네임 판정의 Redis 연결은 단일 노드 Redis만 지원한다");
    }
    RedisStandaloneConfiguration node = shared.getStandaloneConfiguration();
    RedisStandaloneConfiguration copy =
        new RedisStandaloneConfiguration(node.getHostName(), node.getPort());
    copy.setDatabase(node.getDatabase());
    copy.setUsername(node.getUsername());
    copy.setPassword(node.getPassword());

    LettuceClientConfiguration base = shared.getClientConfiguration();
    ClientOptions baseOptions =
        base.getClientOptions()
            .orElseGet(
                () -> ClientOptions.builder().timeoutOptions(TimeoutOptions.enabled()).build());
    ClientOptions options =
        baseOptions
            .mutate()
            .socketOptions(baseOptions.getSocketOptions().mutate().connectTimeout(TIMEOUT).build())
            .disconnectedBehavior(ClientOptions.DisconnectedBehavior.REJECT_COMMANDS)
            .build();
    LettuceClientConfiguration.LettuceClientConfigurationBuilder builder =
        LettuceClientConfiguration.builder();
    if (base.isUseSsl()) {
      LettuceClientConfiguration.LettuceSslClientConfigurationBuilder ssl =
          builder.useSsl().verifyPeer(base.getVerifyMode());
      if (base.isStartTls()) {
        ssl.startTls();
      }
    }
    base.getClientResources().ifPresent(builder::clientResources);
    base.getClientName().ifPresent(builder::clientName);
    base.getRedisCredentialsProviderFactory().ifPresent(builder::redisCredentialsProviderFactory);

    LettuceConnectionFactory factory =
        new LettuceConnectionFactory(
            copy, builder.clientOptions(options).commandTimeout(TIMEOUT).build());
    factory.start();
    return factory;
  }

  @Override
  public void destroy() {
    factory.destroy();
  }
}
