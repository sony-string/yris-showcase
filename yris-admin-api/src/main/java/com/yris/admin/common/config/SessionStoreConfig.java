package com.yris.admin.common.config;

import com.yris.admin.common.security.FallbackSessionRepository;
import java.time.Duration;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.serializer.RedisSerializer;
import org.springframework.session.MapSessionRepository;
import org.springframework.session.config.annotation.web.http.EnableSpringHttpSession;
import org.springframework.session.data.redis.RedisSessionRepository;

/**
 * 세션 저장소 배선 — Redis, 닿지 못하면 프로세스 메모리(SD-5).
 *
 * <p>저장소를 직접 등록하므로 Boot의 Redis 세션 자동설정은 물러난다(그쪽은 저장소 빈이 없을 때만 선다). 그래서 그 자동설정이 하던 두 가지 — 키 접두와 유휴
 * 만료 — 를 여기서 직접 정한다. 쿠키는 그대로 Boot가 {@code server.servlet.session.cookie.*}로 만든다.
 *
 * <p>템플릿 구성은 Spring Session이 자기 저장소에 쓰는 것과 같다(키·해시 키는 문자열, 값은 JDK 직렬화). 세션 속성 둘({@code
 * String}·{@code Instant})이 그대로 실린다.
 */
@Configuration(proxyBeanMethods = false)
@EnableSpringHttpSession
public class SessionStoreConfig {

  /** 공유 노드에서 키는 서비스별 접두로만 갈린다 — 실제 키는 {@code admin:session:sessions:<id>}다. */
  static final String KEY_NAMESPACE = "admin:session";

  /**
   * @param sessionTtl 유휴 만료(Redis 키 TTL)를 절대 만료와 같은 값으로 둔다. 마지막 접근 시각이 언제나 발급 시각 이후라 유휴가 절대보다 먼저 오는
   *     일이 없다 — 만료를 판정하는 주체가 인터셉터 하나로 고정된다
   */
  @Bean
  public FallbackSessionRepository sessionRepository(
      RedisConnectionFactory redisConnectionFactory,
      @Value("${yris.admin.session.ttl:P1D}") Duration sessionTtl) {
    RedisTemplate<String, Object> template = new RedisTemplate<>();
    template.setKeySerializer(RedisSerializer.string());
    template.setHashKeySerializer(RedisSerializer.string());
    template.setConnectionFactory(redisConnectionFactory);
    template.afterPropertiesSet();

    RedisSessionRepository redis = new RedisSessionRepository(template);
    redis.setRedisKeyNamespace(KEY_NAMESPACE);
    redis.setDefaultMaxInactiveInterval(sessionTtl);

    return new FallbackSessionRepository(
        redis, new MapSessionRepository(new ConcurrentHashMap<>()));
  }
}
