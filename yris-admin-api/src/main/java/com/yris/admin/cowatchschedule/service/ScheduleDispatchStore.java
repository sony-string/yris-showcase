package com.yris.admin.cowatchschedule.service;

import com.yris.admin.cowatchschedule.entity.CowatchScheduleDispatch;
import com.yris.admin.cowatchschedule.repository.CowatchScheduleDispatchRepository;
import java.time.Instant;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * {@code yris_admin.cowatch_schedule_dispatch} 쓰기 경계 — 차지·다시 차지·봇 적기·계정 놓기·끝.
 *
 * <p>문장 하나마다 트랜잭션 하나다. 감독·core 호출은 이 경계 밖에서 하고 결과만 적는다 — 외부 호출 동안 행 잠금을 쥐지 않는다. 쓰기는 모두 조건부라 «1행 = 이
 * 태스크 몫»으로 판정한다.
 */
@Service
@Transactional(transactionManager = "transactionManager")
public class ScheduleDispatchStore {

  private final CowatchScheduleDispatchRepository repository;

  public ScheduleDispatchStore(CowatchScheduleDispatchRepository repository) {
    this.repository = repository;
  }

  /**
   * 끝나지 않은 차지 전부와, 문이 열린 편성의 차지(끝난 것 포함).
   *
   * @return 편성 ID별 차지 행
   */
  @Transactional(transactionManager = "transactionManager", readOnly = true)
  public Map<UUID, DispatchClaim> claims(Collection<UUID> openSlotIds) {
    Map<UUID, DispatchClaim> claims = new LinkedHashMap<>();
    repository.findUnfinished().forEach(row -> claims.put(row.getSlotId(), toClaim(row)));
    if (!openSlotIds.isEmpty()) {
      repository
          .findAllById(openSlotIds)
          .forEach(row -> claims.putIfAbsent(row.getSlotId(), toClaim(row)));
    }
    return claims;
  }

  /** 처음 차지 — 넣었으면 true. 동시에 넣은 다른 태스크가 있으면 하나만 true 다. */
  public boolean claim(UUID slotId, UUID accountUid, Instant now) {
    return repository.claim(slotId, accountUid, now) == 1;
  }

  /**
   * 다시 차지 — 읽은 횟수 그대로이고 막 차지한 행이 아닐 때만. 차지했으면 true.
   *
   * @param leaseBefore 마지막 차지가 이 시각 이하여야 한다
   */
  public boolean retake(
      UUID slotId, int attempt, UUID accountUid, Instant now, Instant leaseBefore) {
    return repository.retake(slotId, attempt, accountUid, now, leaseBefore) == 1;
  }

  /** 봇을 적는다 — 그 차지 그대로일 때만. 적었으면 true. */
  public boolean recordBot(UUID slotId, int attempt, UUID botId, String instanceId, Instant now) {
    return repository.recordBot(slotId, attempt, botId, instanceId, now) == 1;
  }

  /** 고른 계정을 놓는다 — 감독이 그 계정을 거절했다. */
  public void releaseAccount(UUID slotId, int attempt) {
    repository.releaseAccount(slotId, attempt);
  }

  /** 끝 — 끝냈으면 true. 이미 끝났거나 다른 태스크가 다시 차지했으면 false. */
  public boolean finish(UUID slotId, int attempt, Instant now) {
    return repository.finish(slotId, attempt, now) == 1;
  }

  private static DispatchClaim toClaim(CowatchScheduleDispatch row) {
    return new DispatchClaim(
        row.getSlotId(),
        row.getBotId(),
        row.getAccountUid(),
        row.getInstanceId(),
        row.getAttempt(),
        row.getUpdatedAt(),
        row.getFinishedAt());
  }
}
