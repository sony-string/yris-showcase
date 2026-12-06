package com.yris.cowatch.presence.service;

import com.yris.cowatch.common.event.HostChanged;
import com.yris.cowatch.presence.repository.PresenceRedisRepository;
import java.time.Clock;
import java.time.Instant;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * 방장 변경 — 사건을 낸 스레드에서 동기로 타이머를 새 방장에 맞추고(옛 유예 지움, 새 방장이 없으면 유예) 확인 발행을 예약한다. 같은 사건을 다시 받아도 결과가 같다.
 * 방장 변경도 목록 버전을 올리므로 발행 요청 대신 예약만 한다(2초 안에 나간다).
 */
@Component
public class HostChangePresenceListener {

  private final PresenceRedisRepository repository;
  private final PresenceMetrics metrics;
  private final Clock clock;

  public HostChangePresenceListener(
      PresenceRedisRepository repository, PresenceMetrics metrics, Clock clock) {
    this.repository = repository;
    this.metrics = metrics;
    this.clock = clock;
  }

  /** 두 쓰기는 서로 기대지 않는다 — 타이머 확인이 실패해도 확인 발행은 예약해 새 방장이 2초 안에 목록 변화분으로 나가게 한다. */
  @EventListener
  void onHostChanged(HostChanged changed) {
    Instant now = clock.instant();
    RuntimeException failure = null;
    try {
      repository.reserveViewerCount(changed.roomId(), now);
    } catch (RuntimeException e) {
      failure = e;
    }
    try {
      metrics.graceStarted(
          false, repository.ensureTimers(changed.roomId(), now).graceStarted() ? 1 : 0);
    } catch (RuntimeException e) {
      if (failure == null) {
        failure = e;
      } else {
        failure.addSuppressed(e);
      }
    }
    if (failure != null) {
      throw failure;
    }
  }
}
