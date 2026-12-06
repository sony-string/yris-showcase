package com.yris.admin.common.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.session.MapSession;
import org.springframework.session.MapSessionRepository;
import org.springframework.session.Session;
import org.springframework.session.SessionRepository;

/** Redis가 닿을 때와 닿지 않을 때 세션이 어디에 살고 어디서 찾히는가(SD-5 동작 표). */
class FallbackSessionRepositoryTest {

  private FakeRedis redis;
  private MapSessionRepository memory;
  private FallbackSessionRepository repository;

  @BeforeEach
  void setUp() {
    redis = new FakeRedis();
    memory = new MapSessionRepository(new ConcurrentHashMap<>());
    repository = new FallbackSessionRepository(redis, memory);
  }

  @Nested
  @DisplayName("평시")
  class Normal {

    @Test
    @DisplayName("발급한 세션은 Redis에 살고 메모리에는 없다")
    void savesToRedis() {
      Session session = issue();

      assertThat(redis.store).containsKey(session.getId());
      assertThat(memory.findById(session.getId())).isNull();
      assertThat(repository.findById(session.getId()))
          .extracting(found -> found.getAttribute(AdminSession.ACCOUNT_ID))
          .isEqualTo("admin-example");
    }
  }

  @Nested
  @DisplayName("Redis 장애")
  class Outage {

    @Test
    @DisplayName("발급한 세션이 메모리로 넘어가 다음 요청에서 찾힌다")
    void loginFallsBackToMemory() {
      redis.down = true;

      Session session = issue();

      assertThat(repository.findById(session.getId()))
          .isInstanceOf(MapSession.class)
          .extracting(found -> found.getAttribute(AdminSession.ACCOUNT_ID))
          .isEqualTo("admin-example");
    }

    @Test
    @DisplayName("Redis에만 있던 세션은 찾지 못한다 — 기존 세션은 살리지 않는다")
    void redisOnlySessionIsLost() {
      Session session = issue();
      redis.down = true;

      assertThat(repository.findById(session.getId())).isNull();
    }

    @Test
    @DisplayName("폐기가 Redis 실패에도 예외 없이 메모리 세션을 지운다")
    void deleteSurvivesOutage() {
      redis.down = true;
      Session session = issue();

      assertThatCode(() -> repository.deleteById(session.getId())).doesNotThrowAnyException();
      assertThat(repository.findById(session.getId())).isNull();
    }

    @Test
    @DisplayName("메모리로 넘어간 세션은 같은 요청에서 다시 저장돼도 Redis를 두드리지 않는다")
    void fallenBackSessionStaysInMemory() {
      redis.down = true;
      Session session = issue();
      redis.down = false;

      repository.save(session);

      assertThat(redis.store).doesNotContainKey(session.getId());
    }
  }

  @Nested
  @DisplayName("복구 뒤")
  class Recovery {

    @Test
    @DisplayName("장애 중 만든 메모리 세션이 그대로 찾힌다 — Redis로 옮기지 않는다")
    void memorySessionSurvivesRecovery() {
      redis.down = true;
      Session session = issue();
      redis.down = false;

      assertThat(repository.findById(session.getId())).isInstanceOf(MapSession.class);
      assertThat(redis.store).doesNotContainKey(session.getId());
    }

    @Test
    @DisplayName("새로 발급한 세션은 다시 Redis에 산다")
    void newSessionGoesBackToRedis() {
      redis.down = true;
      issue();
      redis.down = false;

      Session session = issue();

      assertThat(redis.store).containsKey(session.getId());
    }
  }

  private Session issue() {
    Session session = repository.createSession();
    session.setAttribute(AdminSession.ACCOUNT_ID, "admin-example");
    session.setAttribute(AdminSession.ISSUED_AT, Instant.parse("2026-10-15T00:00:00Z"));
    repository.save(session);
    return session;
  }

  /**
   * Redis 저장소 흉내. 실물처럼 {@link MapSession}이 아닌 타입의 세션을 돌려준다 — 래퍼가 그 타입 차이로 저장소를 가른다.
   *
   * <p>{@code down}이면 실물의 접속 실패와 같은 예외를 던진다.
   */
  private static final class FakeRedis implements SessionRepository<Session> {

    private final Map<String, MapSession> store = new HashMap<>();
    private boolean down;

    @Override
    public Session createSession() {
      return new RedisLikeSession(new MapSession());
    }

    @Override
    public void save(Session session) {
      failIfDown();
      store.put(session.getId(), new MapSession(session));
    }

    @Override
    public Session findById(String id) {
      failIfDown();
      MapSession stored = store.get(id);
      return stored == null ? null : new RedisLikeSession(new MapSession(stored));
    }

    @Override
    public void deleteById(String id) {
      failIfDown();
      store.remove(id);
    }

    private void failIfDown() {
      if (down) {
        throw new RedisConnectionFailureException("redis is down");
      }
    }
  }

  private record RedisLikeSession(MapSession delegate) implements Session {

    @Override
    public String getId() {
      return delegate.getId();
    }

    @Override
    public String changeSessionId() {
      return delegate.changeSessionId();
    }

    @Override
    public <T> T getAttribute(String attributeName) {
      return delegate.getAttribute(attributeName);
    }

    @Override
    public Set<String> getAttributeNames() {
      return delegate.getAttributeNames();
    }

    @Override
    public void setAttribute(String attributeName, Object attributeValue) {
      delegate.setAttribute(attributeName, attributeValue);
    }

    @Override
    public void removeAttribute(String attributeName) {
      delegate.removeAttribute(attributeName);
    }

    @Override
    public Instant getCreationTime() {
      return delegate.getCreationTime();
    }

    @Override
    public void setLastAccessedTime(Instant lastAccessedTime) {
      delegate.setLastAccessedTime(lastAccessedTime);
    }

    @Override
    public Instant getLastAccessedTime() {
      return delegate.getLastAccessedTime();
    }

    @Override
    public void setMaxInactiveInterval(Duration interval) {
      delegate.setMaxInactiveInterval(interval);
    }

    @Override
    public Duration getMaxInactiveInterval() {
      return delegate.getMaxInactiveInterval();
    }

    @Override
    public boolean isExpired() {
      return delegate.isExpired();
    }
  }
}
