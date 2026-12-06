package com.yris.admin.cowatchschedule.controller.external;

import com.yris.admin.common.security.AuthenticatedAdmin;
import com.yris.admin.cowatchschedule.dto.api.external.response.CowatchScheduleResponse;
import com.yris.admin.cowatchschedule.dto.api.external.response.CowatchScheduleSlotResponse;
import com.yris.admin.cowatchschedule.dto.interdomain.command.CancelCowatchScheduleSlotCommand;
import com.yris.admin.cowatchschedule.dto.interdomain.command.CreateCowatchScheduleSlotCommand;
import com.yris.admin.cowatchschedule.dto.interdomain.result.CowatchScheduleResult;
import com.yris.admin.cowatchschedule.dto.interdomain.result.CowatchScheduleSlotResult;
import com.yris.admin.cowatchschedule.service.CowatchScheduleService;
import java.util.Map;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;

/**
 * 같이보기 편성표 — 어드민 화면용 경로 3개(편성표 계약 v2 「admin-api가 따를 것」). 조회·운영 편성 넣기·운영 편성 취소.
 *
 * <p>시계 봇 관리({@code /v1/cowatch-bots})와 같은 규칙이다: 모두 어드민 세션이 필요하고(D-18 — 권한 등급은 없다) 성공은 200 이다. POST
 * 는 JSON 본문만 받는다(다른 타입은 415 {@code invalid-request}). 본문과 경로 {@code slotId}는 원문 그대로 서비스로 넘긴다 — JSON
 * 타입 검사·UUID 꼴 검사가 서비스에 있다. 행위자는 세션에서 온다. DB 실패 503 은 같은 패키지의 {@link
 * CowatchScheduleUpstreamAdvice}가 낸다.
 */
@RestController
@RequestMapping("/v1/cowatch-schedule")
public class CowatchScheduleController {

  private final CowatchScheduleService scheduleService;

  public CowatchScheduleController(CowatchScheduleService scheduleService) {
    this.scheduleService = scheduleService;
  }

  /** 이번 주 편성표 — 취소 안 된 편성, 시작 시각 순. 페이지 없음. */
  @GetMapping
  public CowatchScheduleResponse week() {
    CowatchScheduleResult result = scheduleService.week();
    return new CowatchScheduleResponse(
        result.weekStart(),
        result.weekEnd(),
        result.slots().stream().map(CowatchScheduleController::slot).toList());
  }

  /** 운영 편성 넣기 — 넣은 편성 한 칸({@code scheduledBy} null)을 200 으로 돌려준다. */
  @PostMapping(path = "/slots", consumes = MediaType.APPLICATION_JSON_VALUE)
  public CowatchScheduleSlotResponse create(
      @RequestBody JsonNode body, @AuthenticatedAdmin String actorName) {
    return slot(scheduleService.create(new CreateCowatchScheduleSlotCommand(body, actorName)));
  }

  /** 운영 편성 취소 — 행은 지우지 않고 취소로 표시한다. 빈 객체 200. */
  @DeleteMapping("/slots/{slotId}")
  public Map<String, Object> cancel(
      @PathVariable String slotId, @AuthenticatedAdmin String actorName) {
    scheduleService.cancel(new CancelCowatchScheduleSlotCommand(slotId, actorName));
    return Map.of();
  }

  private static CowatchScheduleSlotResponse slot(CowatchScheduleSlotResult result) {
    CowatchScheduleSlotResult.ScheduledBy scheduledBy = result.scheduledBy();
    return new CowatchScheduleSlotResponse(
        result.slotId(),
        result.startsAt(),
        result.endsAt(),
        result.opensAt(),
        new CowatchScheduleSlotResponse.Anime(
            result.anime().cowatchTitleId(),
            result.anime().title(),
            result.anime().coverAssetUrl()),
        new CowatchScheduleSlotResponse.EpisodeRange(
            episode(result.episodeRange().start()), episode(result.episodeRange().end())),
        scheduledBy == null
            ? null
            : new CowatchScheduleSlotResponse.ScheduledBy(
                scheduledBy.userId(), scheduledBy.nickname(), scheduledBy.nicknameCode()),
        result.status().name(),
        result.roomId(),
        result.deletable(),
        result.provider());
  }

  private static CowatchScheduleSlotResponse.Episode episode(
      CowatchScheduleSlotResult.Episode episode) {
    return new CowatchScheduleSlotResponse.Episode(
        episode.cowatchEpisodeId(), episode.season(), episode.episode());
  }
}
