package com.yris.cowatch.schedule.service;

import com.yris.cowatch.schedule.dto.interdomain.result.DiscordCancelledSlotResult;
import com.yris.cowatch.schedule.dto.interdomain.result.DiscordSlotResult;
import com.yris.cowatch.schedule.repository.ScheduleSlotRepository;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Service;

/**
 * 편성 행의 디스코드 이벤트 칸 — 디스코드 맞추기 작업(SPEC-FDH-404)이 부른다. 편성 표만 본다. 문장마다 자동 커밋이다(디스코드 호출은 부르는 쪽이 트랜잭션
 * 밖에서 한다).
 */
@Service
public class ScheduleDiscordEvents {

  private final ScheduleSlotRepository slots;

  public ScheduleDiscordEvents(ScheduleSlotRepository slots) {
    this.slots = slots;
  }

  /**
   * 이벤트를 만들 편성 — 취소 안 됐고 이벤트 ID가 없으며 {@code after}보다 뒤에 시작하는 편성을 시작 시각 순으로.
   *
   * @param after 이보다 이르게 시작하는 편성은 고르지 않는다
   */
  public List<DiscordSlotResult> withoutEvent(Instant after) {
    return slots.findWithoutDiscordEvent(after).stream()
        .map(
            row ->
                new DiscordSlotResult(
                    row.id(),
                    row.startsAt(),
                    row.endsAt(),
                    row.cowatchTitleId(),
                    row.startCowatchEpisodeId(),
                    row.endCowatchEpisodeId(),
                    row.provider()))
        .toList();
  }

  /** 취소됐는데 이벤트가 남은 편성 — 시작 시각과 관계없이. */
  public List<DiscordCancelledSlotResult> cancelledWithEvent() {
    return slots.findCancelledWithDiscordEvent().entrySet().stream()
        .map(e -> new DiscordCancelledSlotResult(e.getKey(), e.getValue()))
        .toList();
  }

  /**
   * 만든 이벤트 ID를 적는다.
   *
   * @return 적었으면 true — 거짓이면 편성이 없거나 이미 다른 이벤트 ID가 적혀 있다
   */
  public boolean recordEvent(UUID slotId, String eventId) {
    return slots.recordDiscordEvent(slotId, eventId) > 0;
  }

  /** 지운 이벤트 ID를 비운다 — 그 이벤트 ID가 적힌 행만. */
  public void clearEvent(UUID slotId, String eventId) {
    slots.clearDiscordEvent(slotId, eventId);
  }
}
