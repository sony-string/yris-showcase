package com.yris.cowatch.common.config;

import io.lettuce.core.RedisClient;
import io.lettuce.core.RedisURI;
import io.lettuce.core.api.StatefulRedisConnection;
import java.time.Duration;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;

/**
 * 채팅 전용 Redis 연결 — 명령 제한 시간 200ms.
 *
 * <p>접속 정보는 방 담당과 같은 Boot 구성({@code spring.data.redis.*})을 쓰되, 연결은 따로 연다. 제한 시간을 채팅 호출에만 걸기 위해서다 —
 * Redis가 느리면 중복 저장보다 실패가 낫고, 전역 제한 시간을 줄이면 방 담당의 Redis 호출까지 영향을 받는다. 비동기 명령으로 써서 STOMP 수신 스레드가
 * Redis를 기다리지 않는다.
 */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(ChatFloodProperties.class)
public class ChatRedisConfig {

  /**
   * 채팅 전용 클라이언트 — 접속 정보와 I/O 스레드({@code ClientResources})는 공용 팩터리 것을 쓰고 클라이언트만 따로 둔다.
   *
   * <p>공용 팩터리의 클라이언트를 빌려 연결을 열면, 팩터리가 수명 주기 정지·재시작(테스트 컨텍스트 멈춤) 때 클라이언트를 새로 띄우면서 그 연결이 닫힌 채 남는다.
   *
   * @param connectionFactory Boot가 구성한 공용 연결 팩터리 — 접속 정보만 빌린다
   */
  @Bean(destroyMethod = "shutdown")
  public RedisClient chatRedisClient(LettuceConnectionFactory connectionFactory) {
    RedisURI uri =
        RedisURI.builder()
            .withHost(connectionFactory.getHostName())
            .withPort(connectionFactory.getPort())
            .withDatabase(connectionFactory.getDatabase())
            .withSsl(connectionFactory.isUseSsl())
            .build();
    if (connectionFactory.getPassword() != null) {
      uri.setAuthentication(connectionFactory.getPassword().toCharArray());
    }
    return connectionFactory
        .getClientConfiguration()
        .getClientResources()
        .map(resources -> RedisClient.create(resources, uri))
        .orElseGet(() -> RedisClient.create(uri));
  }

  /**
   * 채팅 전용 연결.
   *
   * @param chatRedisClient 채팅 전용 클라이언트
   */
  @Bean(destroyMethod = "close")
  public StatefulRedisConnection<String, String> chatRedisConnection(RedisClient chatRedisClient) {
    StatefulRedisConnection<String, String> connection = chatRedisClient.connect();
    connection.setTimeout(Duration.ofMillis(200));
    return connection;
  }
}
