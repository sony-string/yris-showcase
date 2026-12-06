package com.yris.admin.cowatchschedule.service;

import com.yris.admin.crossdb.cowatch.entity.ScheduleSlot;
import com.yris.admin.crossdb.cowatch.repository.ScheduleSlotRepository;
import java.time.Duration;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 같이보기 편성 읽기({@code yris_cowatch.schedule_slot}) — 편성 실행과 편성표 조회의 재료. 읽기 전용 {@code
 * cowatchTransactionManager} 트랜잭션이다.
 *
 * <p>어드민 차지 쓰기({@link ScheduleDispatchStore})와 한 트랜잭션에 섞지 않는다 — 읽기를 먼저 끝낸다. 취소된 편성은 둘 다 거른다 — 차지 행만
 * 남은 취소 편성은 사라진 편성과 같아 판정이 봇을 끄고 지운 뒤 차지를 끝낸다.
 */
@Service
@Transactional(transactionManager = "cowatchTransactionManager", readOnly = true)
public class ScheduleSlotReader {

  private final ScheduleSlotRepository repository;

  public ScheduleSlotReader(ScheduleSlotRepository repository) {
    this.repository = repository;
  }

  /** 문이 열린 편성 — 취소되지 않았고 {@code startsAt − openLead ≤ now < endsAt}, 시작 시각 순. */
  public List<DispatchSlot> open(Instant now, Duration openLead) {
    return repository
        .findDue(now.minus(ScheduleSlotRules.MAX_DURATION), now.plus(openLead), now)
        .stream()
        .map(ScheduleSlotReader::toSlot)
        .toList();
  }

  /** 그 편성들 — 없는(지운)·취소된 편성은 빠진다. */
  public List<DispatchSlot> byIds(Collection<UUID> ids) {
    if (ids.isEmpty()) {
      return List.of();
    }
    return repository.findActiveByIds(ids).stream().map(ScheduleSlotReader::toSlot).toList();
  }

  /**
   * 편성표 한 주 — 취소되지 않았고 시작이 {@code weekEnd} 전이며, 이번 주에 시작했거나 아직 안 끝난 편성(지난 주에 시작해 도는 중인 편성 포함). 시작
   * 시각 순.
   */
  public List<ScheduleBoardSlot> week(Instant weekStart, Instant weekEnd, Instant now) {
    return repository.findWeek(weekStart, weekEnd, now).stream()
        .map(ScheduleSlotReader::toBoardSlot)
        .toList();
  }

  private static ScheduleBoardSlot toBoardSlot(ScheduleSlot slot) {
    return new ScheduleBoardSlot(
        slot.getId(),
        slot.getStartsAt(),
        slot.getEndsAt(),
        slot.getCowatchTitleId(),
        slot.getStartCowatchEpisodeId(),
        slot.getEndCowatchEpisodeId(),
        slot.getScheduledBy(),
        slot.getRoomUid(),
        slot.getProvider());
  }

  private static DispatchSlot toSlot(ScheduleSlot slot) {
    return new DispatchSlot(
        slot.getId(),
        slot.getStartsAt(),
        slot.getEndsAt(),
        slot.getCowatchTitleId(),
        slot.getStartCowatchEpisodeId(),
        slot.getEndCowatchEpisodeId(),
        slot.getProvider());
  }
}
