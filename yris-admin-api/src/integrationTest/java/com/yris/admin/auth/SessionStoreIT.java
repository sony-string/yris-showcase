package com.yris.admin.auth;

import static org.assertj.core.api.Assertions.assertThat;

import com.yris.admin.common.config.SessionStoreConfig;
import com.yris.admin.common.security.AdminSession;
import com.yris.admin.testsupport.AdminAccountFixtures;
import com.yris.admin.testsupport.PostgresWebSpringBootTest;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import java.util.concurrent.TimeUnit;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.session.Session;

/**
 * 세션이 프로세스 밖(Redis)에 사는가 — 재배포·Spot 교체에도 로그인이 유지되는 근거(SD-5).
 *
 * <p>재기동은 같은 Redis를 보는 <strong>새 저장소 인스턴스</strong>로 흉내 낸다. 새 프로세스의 메모리는 비어 있으므로, 거기서 찾힌다는 것은 세션이
 * 메모리가 아니라 Redis에서 왔다는 뜻이다.
 */
@PostgresWebSpringBootTest
class SessionStoreIT {

  private static final Duration TTL = Duration.ofDays(1);

  @LocalServerPort private int port;

  @Autowired private DataSource dataSource;
  @Autowired private RedisConnectionFactory redisConnectionFactory;

  private AdminApiClient api;
  private StringRedisTemplate redis;

  @BeforeEach
  void setUp() {
    api = new AdminApiClient(port);
    redis = new StringRedisTemplate(redisConnectionFactory);
    AdminAccountFixtures.insertAll(dataSource);
  }

  @Test
  @DisplayName("재기동한 프로세스가 같은 식별자로 세션을 찾는다")
  void survivesRestart() {
    String sessionId = sessionIdOf(loginCookie());

    Session restored =
        new SessionStoreConfig().sessionRepository(redisConnectionFactory, TTL).findById(sessionId);

    assertThat(restored).isNotNull();
    assertThat(restored.<String>getAttribute(AdminSession.ACCOUNT_ID))
        .isEqualTo(AdminAccountFixtures.KYP.id());
  }

  @Test
  @DisplayName("세션 키는 admin:session: 접두 아래에 생긴다 — 공유 노드에서 서비스별 접두로만 키가 갈린다")
  void keyIsNamespaced() {
    String sessionId = sessionIdOf(loginCookie());

    assertThat(redis.hasKey("admin:session:sessions:" + sessionId)).isTrue();
  }

  @Test
  @DisplayName("Redis 키 TTL이 절대 만료보다 짧지 않다 — 유휴 만료가 절대 만료를 앞지르지 않는다")
  void idleTtlNeverPreemptsAbsoluteExpiry() {
    String sessionId = sessionIdOf(loginCookie());

    Long ttlSeconds = redis.getExpire("admin:session:sessions:" + sessionId, TimeUnit.SECONDS);

    // 키 TTL은 마지막 접근 + 수명이다. 방금 발급했으므로 수명에서 몇 초 안쪽이어야 한다.
    assertThat(ttlSeconds).isBetween(TTL.minusMinutes(1).toSeconds(), TTL.toSeconds());
  }

  private String loginCookie() {
    return api.login(AdminAccountFixtures.KYP.id(), AdminAccountFixtures.KYP.password())
        .sessionCookie()
        .orElseThrow();
  }

  /** 쿠키 직렬화기는 식별자를 Base64로 싣는다(Spring Session 기본값). */
  private static String sessionIdOf(String cookie) {
    String value = cookie.substring(cookie.indexOf('=') + 1);
    return new String(Base64.getDecoder().decode(value), StandardCharsets.UTF_8);
  }
}
