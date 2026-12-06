package com.yris.admin.cowatchbot.controller.external;

import com.yris.admin.common.security.AuthenticatedAdmin;
import com.yris.admin.cowatchbot.dto.api.external.request.CowatchBotCreateRequest;
import com.yris.admin.cowatchbot.dto.api.external.request.CowatchBotSettingsRequest;
import com.yris.admin.cowatchbot.dto.api.external.response.CowatchBotDetailBody;
import com.yris.admin.cowatchbot.dto.api.external.response.CowatchBotDetailResponse;
import com.yris.admin.cowatchbot.dto.api.external.response.CowatchBotEventListResponse;
import com.yris.admin.cowatchbot.dto.api.external.response.CowatchBotListResponse;
import com.yris.admin.cowatchbot.dto.interdomain.command.ChangeCowatchBotSettingsCommand;
import com.yris.admin.cowatchbot.dto.interdomain.command.CreateCowatchBotCommand;
import com.yris.admin.cowatchbot.dto.interdomain.command.DeleteCowatchBotCommand;
import com.yris.admin.cowatchbot.dto.interdomain.command.RunCowatchBotCommand;
import com.yris.admin.cowatchbot.dto.interdomain.command.StopCowatchBotCommand;
import com.yris.admin.cowatchbot.dto.interdomain.query.CowatchBotDetailQuery;
import com.yris.admin.cowatchbot.dto.interdomain.query.CowatchBotEventsQuery;
import com.yris.admin.cowatchbot.service.CowatchBotService;
import java.util.Map;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;

/**
 * 같이보기 시계 봇 관리 — 어드민 화면용 경로 8개(ARCH-FDH-307 §5 ① · 봇 추가·실행 본문은 ARCH-FDH-336 §5 ①). 모두 어드민 세션이
 * 필요하고(D-18) 성공은 200 이다(LD-19).
 *
 * <p>POST·PUT 은 JSON 본문만 받는다 — 다른 타입은 415 {@code invalid-request}다({@code MemberController} 선례). 본문
 * 칸과 경로 {@code botId}는 원문 그대로 서비스로 넘긴다 — 검사 순서(경로 → 본문 형식 → 설정 값 → 명령 흐름)와 JSON 타입 검사가 서비스에 있다.
 * 행위자는 본문이 아니라 세션에서 온다.
 */
@RestController
@RequestMapping("/v1/cowatch-bots")
public class CowatchBotController {

  private final CowatchBotService cowatchBotService;

  public CowatchBotController(CowatchBotService cowatchBotService) {
    this.cowatchBotService = cowatchBotService;
  }

  /** 목록 — 봇 서버에 닿지 못해도 200({@code reachable=false}). */
  @GetMapping
  public CowatchBotListResponse list() {
    return CowatchBotResponses.list(cowatchBotService.list());
  }

  /** 상세 — 봇 서버에 닿지 못하면 200 {@code {botServer}}만. */
  @GetMapping("/{botId}")
  public CowatchBotDetailBody detail(@PathVariable String botId) {
    return CowatchBotResponses.detailBody(
        cowatchBotService.detail(new CowatchBotDetailQuery(botId)));
  }

  /** 최근 기록 — 200건 이하, 최신순, 페이지 없음. */
  @GetMapping("/{botId}/events")
  public CowatchBotEventListResponse events(@PathVariable String botId) {
    return CowatchBotResponses.events(cowatchBotService.events(new CowatchBotEventsQuery(botId)));
  }

  /** 봇 추가 — 고른 시스템 계정으로 만들고 바로 실행. core 첫 RT 를 매번 새로 받으므로 멱등이 아니다. */
  @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE)
  public CowatchBotDetailResponse create(
      @RequestBody CowatchBotCreateRequest request, @AuthenticatedAdmin String actorName) {
    return CowatchBotResponses.detail(
        cowatchBotService.create(
            new CreateCowatchBotCommand(request.accountUid(), request.settings(), actorName)));
  }

  /**
   * 실행 — 본문 {@code {}}(칸은 읽지 않는다, 옛 {@code refreshToken}도 무시). 시작 실패도 200 상세({@code OFF}·{@code
   * CRASHED}).
   */
  @PostMapping(path = "/{botId}/run", consumes = MediaType.APPLICATION_JSON_VALUE)
  public CowatchBotDetailResponse run(
      @PathVariable String botId,
      @RequestBody JsonNode ignored,
      @AuthenticatedAdmin String actorName) {
    return CowatchBotResponses.detail(
        cowatchBotService.run(new RunCowatchBotCommand(botId, actorName)));
  }

  /** 중지 — 본문 {@code {}}(칸은 읽지 않는다). 안 도는 봇도 200. */
  @PostMapping(path = "/{botId}/stop", consumes = MediaType.APPLICATION_JSON_VALUE)
  public CowatchBotDetailResponse stop(
      @PathVariable String botId,
      @RequestBody JsonNode ignored,
      @AuthenticatedAdmin String actorName) {
    return CowatchBotResponses.detail(
        cowatchBotService.stop(new StopCowatchBotCommand(botId, actorName)));
  }

  /** 설정 바꾸기 — 같은 값이면 감독이 버전을 올리지 않는다. */
  @PutMapping(path = "/{botId}/settings", consumes = MediaType.APPLICATION_JSON_VALUE)
  public CowatchBotDetailResponse changeSettings(
      @PathVariable String botId,
      @RequestBody CowatchBotSettingsRequest request,
      @AuthenticatedAdmin String actorName) {
    return CowatchBotResponses.detail(
        cowatchBotService.changeSettings(
            new ChangeCowatchBotSettingsCommand(
                botId, request.settings(), request.applyMode(), actorName)));
  }

  /** 지우기 — 꺼진 봇만. 빈 객체 200. */
  @DeleteMapping("/{botId}")
  public Map<String, Object> delete(
      @PathVariable String botId, @AuthenticatedAdmin String actorName) {
    cowatchBotService.delete(new DeleteCowatchBotCommand(botId, actorName));
    return Map.of();
  }
}
