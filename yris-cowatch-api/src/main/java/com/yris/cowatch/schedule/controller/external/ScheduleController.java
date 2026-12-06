package com.yris.cowatch.schedule.controller.external;

import com.yris.cowatch.common.catalog.OttProvider;
import com.yris.cowatch.common.security.AuthenticatedUser;
import com.yris.cowatch.common.usage.UsageContext;
import com.yris.cowatch.schedule.dto.api.external.request.CreateScheduleSlotRequest;
import com.yris.cowatch.schedule.dto.api.external.response.ScheduleResponse;
import com.yris.cowatch.schedule.dto.api.external.response.ScheduleSlotResponse;
import com.yris.cowatch.schedule.dto.interdomain.command.CancelScheduleSlotCommand;
import com.yris.cowatch.schedule.dto.interdomain.command.CreateScheduleSlotCommand;
import com.yris.cowatch.schedule.dto.interdomain.result.ScheduleResult;
import com.yris.cowatch.schedule.dto.interdomain.result.ScheduleSlotResult;
import com.yris.cowatch.schedule.service.ScheduleService;
import jakarta.validation.Valid;
import java.util.UUID;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * 편성표 — 조회는 비회원도, 넣기·취소는 회원만(편성표 계약). 성공은 모두 200이다(api.md 「성공 상태코드 200 통일」).
 *
 * <p>넣기의 검사 순서 401 → 400 → 403은 인자 순서가 정한다: 인증 사용자 인자가 먼저 풀리고(401), 몸통 검증이 다음이며(400), 시스템 계정
 * 거부(403)는 서비스가 맨 먼저 본다. 취소는 경로 값을 문자열로 받아 서비스가 푼다 — UUID 꼴이 아니어도 400이 아니라 없는 편성(404)이다.
 */
@RestController
public class ScheduleController {

  private final ScheduleService schedule;

  public ScheduleController(ScheduleService schedule) {
    this.schedule = schedule;
  }

  /** 이번 주 편성 전부, 시작 시각 순. 인증이 없다 — {@code Authorization} 헤더가 와도 보지 않는다. */
  @GetMapping("/v1/schedule")
  public ScheduleResponse week() {
    ScheduleResult week = schedule.week();
    return new ScheduleResponse(
        week.weekStart(),
        week.weekEnd(),
        week.slots().stream().map(ScheduleController::toResponse).toList());
  }

  /**
   * 편성 하나를 넣는다 — 200과 넣은 편성({@code SCHEDULED}). 비회원은 403 {@code member-required}다. {@code usage}로
   * 시스템 계정 토큰인지 본다.
   */
  @PostMapping("/v1/schedule/slots")
  public ScheduleSlotResponse create(
      @AuthenticatedUser(guestAllowed = false) UUID userId,
      @Valid @RequestBody CreateScheduleSlotRequest request,
      UsageContext usage) {
    ScheduleSlotResult slot =
        schedule.create(
            new CreateScheduleSlotCommand(
                userId,
                request.cowatchTitleId(),
                request.episodeRange().startCowatchEpisodeId(),
                request.episodeRange().endCowatchEpisodeId(),
                request.startsAt(),
                usage,
                OttProvider.orNetflix(request.provider())));
    return toResponse(slot);
  }

  /**
   * 내 편성을 취소한다 — 200, 응답 본문은 없다. 행은 지우지 않고 취소로 표시한다. 비회원은 403 {@code member-required}다.
   *
   * @param userId 로그인 회원
   * @param slotId 편성 ID — UUID 꼴이 아니면 404 {@code schedule-slot-not-found}
   * @param usage 시스템 계정 토큰인지 본다
   */
  @DeleteMapping("/v1/schedule/slots/{slotId}")
  public void cancel(
      @AuthenticatedUser(guestAllowed = false) UUID userId,
      @PathVariable("slotId") String slotId,
      UsageContext usage) {
    schedule.cancel(new CancelScheduleSlotCommand(userId, slotId, usage));
  }

  private static ScheduleSlotResponse toResponse(ScheduleSlotResult slot) {
    ScheduleSlotResult.ScheduledBy by = slot.scheduledBy();
    return new ScheduleSlotResponse(
        slot.slotId(),
        slot.startsAt(),
        slot.endsAt(),
        slot.anime(),
        slot.episodeRange(),
        by == null
            ? null
            : new ScheduleSlotResponse.ScheduledBy(by.userId(), by.nickname(), by.nicknameCode()),
        slot.status().name(),
        slot.roomId(),
        slot.discordEventId(),
        slot.provider().name());
  }
}
