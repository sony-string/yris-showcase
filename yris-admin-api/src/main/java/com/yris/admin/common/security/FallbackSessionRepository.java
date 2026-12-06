package com.yris.admin.common.security;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.session.MapSession;
import org.springframework.session.MapSessionRepository;
import org.springframework.session.Session;
import org.springframework.session.SessionRepository;

/**
 * 세션을 Redis에 두고, Redis에 닿지 못하면 이 프로세스의 메모리로 넘긴다(SD-5).
 *
 * <p>목적은 장애 중에도 <strong>다시 로그인할 수 있는 것</strong>이다. Redis에만 있던 세션은 장애 동안 찾지 못해 401이 되고, 그 사람이 다시
 * 로그인하면 세션은 메모리에 생긴다. 복구 뒤에도 메모리 세션은 자기 수명까지 유효하며 Redis로 옮기지 않는다 — 조회가 Redis에서 못 찾으면 메모리를 보기 때문이다.
 *
 * <p>어느 저장소의 세션인지는 타입으로 가른다. 메모리 저장소는 {@link MapSession}을 돌려주고, Redis 저장소의 세션 타입은 패키지 밖에서 이름을 부를 수
 * 없어 "{@code MapSession}이 아니면 Redis 것"으로 판정한다.
 *
 * <p>"닿지 못함"은 {@link DataAccessException}이다 — 접속 거부·타임아웃·메모리가 차서 생긴 쓰기 거부(OOM)가 모두 이리로 번역된다. 그 밖의
 * 예외(예: 다른 요청이 지운 세션을 저장하려 할 때의 {@code IllegalStateException})는 삼키지 않는다.
 */
public class FallbackSessionRepository implements SessionRepository<Session> {

  private static final Logger LOG = LoggerFactory.getLogger(FallbackSessionRepository.class);

  private final SessionRepository<Session> redis;
  private final MapSessionRepository memory;

  /**
   * @param redis Redis 저장소. 세션 타입을 넓혀 받지만 이 클래스는 그 저장소가 만든 세션만 되돌려 넘긴다
   */
  @SuppressWarnings("unchecked")
  public FallbackSessionRepository(
      SessionRepository<? extends Session> redis, MapSessionRepository memory) {
    this.redis = (SessionRepository<Session>) redis;
    this.memory = memory;
  }

  /** Redis 저장소의 세션 생성은 I/O가 없다 — 장애 여부는 저장 시점에 갈린다. */
  @Override
  public Session createSession() {
    return redis.createSession();
  }

  @Override
  public void save(Session session) {
    // 이미 메모리로 넘어간 세션은 같은 요청 안에서 다시 저장돼도 메모리에 둔다 — Redis를 다시 두드려 타임아웃을 한 번 더 기다리지 않는다.
    if (session instanceof MapSession memorySession) {
      memory.save(memorySession);
      return;
    }
    if (memory.findById(session.getId()) != null) {
      memory.save(new MapSession(session));
      return;
    }
    try {
      redis.save(session);
    } catch (DataAccessException e) {
      warnFallback("save", e);
      memory.save(new MapSession(session));
    }
  }

  @Override
  public Session findById(String id) {
    try {
      Session found = redis.findById(id);
      if (found != null) {
        return found;
      }
    } catch (DataAccessException e) {
      warnFallback("findById", e);
    }
    return memory.findById(id);
  }

  /** 양쪽에서 지운다. Redis 실패가 로그아웃 응답을 바꾸지 않는다 — 로그아웃은 장애 중에도 200 멱등이다. */
  @Override
  public void deleteById(String id) {
    try {
      redis.deleteById(id);
    } catch (DataAccessException e) {
      warnFallback("deleteById", e);
    }
    memory.deleteById(id);
  }

  /** 계정 ID·세션 식별자는 싣지 않는다(FR-11 — 로그인 이력을 남기지 않는다). */
  private static void warnFallback(String operation, DataAccessException e) {
    LOG.warn(
        "Redis session store {} failed, falling back to memory: {}",
        operation,
        e.getClass().getSimpleName());
  }
}
