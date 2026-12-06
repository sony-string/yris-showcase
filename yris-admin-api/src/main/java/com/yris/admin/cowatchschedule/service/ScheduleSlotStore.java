package com.yris.admin.cowatchschedule.service;

import com.yris.admin.crossdb.cowatch.entity.ScheduleSlot;
import com.yris.admin.crossdb.cowatch.repository.ScheduleSlotRepository;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 운영 편성 쓰기 — {@code yris_cowatch.schedule_slot} 넣기·취소(편성표 계약 v2 「admin-api가 따를 것」).
 *
 * <p>문장 하나마다 {@code cowatchTransactionManager} 트랜잭션 하나다 — 쓰는 DB 가 {@code yris_cowatch} 하나뿐이다. 감사는 이
 * 트랜잭션이 커밋된 뒤 부르는 쪽이 트랜잭션 밖에서 남긴다({@code cross-database.md} §4-4 순서 규약 ②). 시간 겹침·30분 단위·길이·주 시작
 * 값·외래키는 표 제약이 막고 그 예외는 그대로 나간다 — 번역은 부르는 쪽 몫이다.
 */
@Service
@Transactional(transactionManager = "cowatchTransactionManager")
public class ScheduleSlotStore {

  private final ScheduleSlotRepository repository;

  public ScheduleSlotStore(ScheduleSlotRepository repository) {
    this.repository = repository;
  }

  /** 운영 편성 한 줄 넣기 — {@code scheduled_by}·{@code room_uid}·{@code cancelled_at}은 NULL. */
  public void insert(ScheduleBoardSlot slot, Instant weekStart, Instant now) {
    repository.insertOperatorSlot(
        slot.id(),
        weekStart,
        slot.startsAt(),
        slot.endsAt(),
        slot.cowatchTitleId(),
        slot.startCowatchEpisodeId(),
        slot.endCowatchEpisodeId(),
        slot.provider().name(),
        now);
  }

  /**
   * 운영 편성 취소 — 계약의 조건부 UPDATE. 0행이면 같은 트랜잭션에서 그 행을 다시 읽어 까닭을 가른다(없음·취소됨 → 회원 편성 → 방 열림·마감 지남, 이
   * 순서). 조건을 다 맞췄는데 0행인 행(봇이 같은 순간 방을 이음 등 경합)도 「방 열림」이다.
   *
   * @param closesAfter 지금 + 취소 마감 — 시작 시각이 이보다 뒤여야 취소된다
   */
  public CancelOutcome cancel(UUID id, Instant now, Instant closesAfter) {
    int updated = repository.cancelOperatorSlot(id, now, closesAfter);
    Optional<ScheduleSlot> row = repository.findById(id);
    if (updated == 1) {
      return new CancelOutcome(
          CancelOutcome.Kind.CANCELLED,
          row.map(ScheduleSlotStore::toBoardSlot)
              .orElseThrow(() -> new IllegalStateException("취소한 편성 행이 없습니다 — id=" + id)));
    }
    if (row.isEmpty() || row.get().getCancelledAt() != null) {
      return new CancelOutcome(CancelOutcome.Kind.NOT_FOUND, null);
    }
    if (row.get().getScheduledBy() != null) {
      return new CancelOutcome(CancelOutcome.Kind.NOT_OPERATOR, null);
    }
    return new CancelOutcome(CancelOutcome.Kind.OPENED, toBoardSlot(row.get()));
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

  /**
   * 취소 결과.
   *
   * @param slot 취소한(또는 열려서 못 취소한) 편성 — 없음·회원 편성이면 null
   */
  public record CancelOutcome(Kind kind, ScheduleBoardSlot slot) {

    /** 취소됨·없음(이미 취소 포함)·회원 편성·방 열림(마감 지남 포함). */
    public enum Kind {
      CANCELLED,
      NOT_FOUND,
      NOT_OPERATOR,
      OPENED
    }
  }
}
