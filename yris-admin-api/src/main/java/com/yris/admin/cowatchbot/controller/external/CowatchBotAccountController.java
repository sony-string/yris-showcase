package com.yris.admin.cowatchbot.controller.external;

import com.yris.admin.common.security.AuthenticatedAdmin;
import com.yris.admin.cowatchbot.dto.api.external.response.CowatchBotAccountListResponse;
import com.yris.admin.cowatchbot.dto.api.external.response.CowatchBotAccountResponse;
import com.yris.admin.cowatchbot.dto.api.external.response.CowatchBotServerResponse;
import com.yris.admin.cowatchbot.dto.interdomain.command.CreateBotAccountCommand;
import com.yris.admin.cowatchbot.dto.interdomain.command.DeleteBotAccountCommand;
import com.yris.admin.cowatchbot.dto.interdomain.result.BotAccountListResult;
import com.yris.admin.cowatchbot.dto.interdomain.result.BotAccountResult;
import com.yris.admin.cowatchbot.service.CowatchBotAccountService;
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
 * 봇 시스템 계정 — 어드민 화면용 경로 3개(ARCH-FDH-336 §5 ① · SPEC-FDH-336-admin-be §3.1). 모두 어드민 세션이 필요하고(D-18)
 * 성공은 200 이다.
 *
 * <p>POST 는 JSON 본문만 받는다 — 다른 타입은 415 {@code invalid-request}다. 본문과 경로 {@code uid}는 원문 그대로 서비스로 넘긴다
 * — JSON 타입 검사가 서비스에 있다. 행위자는 세션에서 온다. DB 실패 503 은 같은 패키지의 {@link CowatchBotUpstreamAdvice}가 낸다.
 */
@RestController
@RequestMapping("/v1/cowatch-bot-accounts")
public class CowatchBotAccountController {

  private final CowatchBotAccountService accountService;

  public CowatchBotAccountController(CowatchBotAccountService accountService) {
    this.accountService = accountService;
  }

  /** 목록 — 지우지 않은 시스템 계정 전부와 쓰는 봇. 봇 서버에 닿지 못해도 200({@code reachable=false}). */
  @GetMapping
  public CowatchBotAccountListResponse list() {
    BotAccountListResult result = accountService.list();
    return new CowatchBotAccountListResponse(
        new CowatchBotServerResponse(
            result.botServer().reachable(),
            result.botServer().instanceId(),
            result.botServer().startedAt()),
        result.items().stream().map(CowatchBotAccountController::account).toList());
  }

  /** 만들기 — 닉네임만. 다듬지 않고 그대로 저장한다(SD-2). */
  @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE)
  public CowatchBotAccountResponse create(
      @RequestBody JsonNode body, @AuthenticatedAdmin String actorName) {
    return account(accountService.create(new CreateBotAccountCommand(body, actorName)));
  }

  /** 지우기 — 그 계정 봇이 돌면 409. 빈 객체 200. */
  @DeleteMapping("/{uid}")
  public Map<String, Object> delete(
      @PathVariable String uid, @AuthenticatedAdmin String actorName) {
    accountService.delete(new DeleteBotAccountCommand(uid, actorName));
    return Map.of();
  }

  private static CowatchBotAccountResponse account(BotAccountResult result) {
    BotAccountResult.Bot bot = result.bot();
    return new CowatchBotAccountResponse(
        result.uid().toString(),
        result.nickname(),
        result.nicknameCode(),
        result.createdAt(),
        bot == null
            ? null
            : new CowatchBotAccountResponse.Bot(
                bot.botId().toString(), bot.status(), bot.titleKo()));
  }
}
