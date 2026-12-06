package com.yris.admin.cowatch.controller.external;

import com.yris.admin.cowatch.dto.api.external.request.DiscordEventsRequest;
import com.yris.admin.cowatch.dto.api.external.request.DiscordInviteRequest;
import com.yris.admin.cowatch.dto.api.external.response.DiscordEventsResponse;
import com.yris.admin.cowatch.dto.api.external.response.DiscordInviteResponse;
import com.yris.admin.cowatch.dto.interdomain.command.ChangeDiscordEventsCommand;
import com.yris.admin.cowatch.dto.interdomain.command.ChangeDiscordInviteCommand;
import com.yris.admin.cowatch.service.CowatchDiscordService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 디스코드 설정 — 초대 링크와 편성 이벤트 스위치 조회·변경(SPEC-FDH-404 §3). 인증은 다른 어드민 API와 같은 로그인 세션이다. 응답은 바꾼 뒤의 값이다.
 */
@RestController
@RequestMapping("/v1/cowatch-settings")
public class CowatchDiscordController {

  private final CowatchDiscordService discordService;

  public CowatchDiscordController(CowatchDiscordService discordService) {
    this.discordService = discordService;
  }

  @GetMapping("/discord-invite")
  public DiscordInviteResponse invite() {
    return new DiscordInviteResponse(discordService.invite().inviteUrl());
  }

  @PutMapping("/discord-invite")
  public DiscordInviteResponse changeInvite(@RequestBody DiscordInviteRequest request) {
    return new DiscordInviteResponse(
        discordService
            .changeInvite(new ChangeDiscordInviteCommand(request.inviteUrl()))
            .inviteUrl());
  }

  @GetMapping("/discord-events")
  public DiscordEventsResponse events() {
    return new DiscordEventsResponse(discordService.events().enabled());
  }

  @PutMapping("/discord-events")
  public DiscordEventsResponse changeEvents(@RequestBody DiscordEventsRequest request) {
    return new DiscordEventsResponse(
        discordService.changeEvents(new ChangeDiscordEventsCommand(request.enabled())).enabled());
  }
}
