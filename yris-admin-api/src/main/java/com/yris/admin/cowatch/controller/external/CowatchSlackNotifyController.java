package com.yris.admin.cowatch.controller.external;

import com.yris.admin.cowatch.dto.api.external.request.SlackNotifyRequest;
import com.yris.admin.cowatch.dto.api.external.response.SlackNotifyResponse;
import com.yris.admin.cowatch.dto.interdomain.command.ChangeSlackNotifyCommand;
import com.yris.admin.cowatch.service.CowatchSlackNotifyService;
import com.yris.admin.cowatch.service.SlackNotifyKind;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 같이보기 Slack 알림 스위치 — 알림 종류마다 조회·켜기·끄기(SPEC-FDH-300 §3). 인증은 다른 어드민 API와 같은 로그인 세션이다. 응답은 바꾼 뒤의
 * 값이다.
 */
@RestController
@RequestMapping("/v1/cowatch-settings")
public class CowatchSlackNotifyController {

  private final CowatchSlackNotifyService slackNotifyService;

  public CowatchSlackNotifyController(CowatchSlackNotifyService slackNotifyService) {
    this.slackNotifyService = slackNotifyService;
  }

  @GetMapping("/chat-slack-notify")
  public SlackNotifyResponse chat() {
    return current(SlackNotifyKind.CHAT);
  }

  @PutMapping("/chat-slack-notify")
  public SlackNotifyResponse changeChat(@RequestBody SlackNotifyRequest request) {
    return change(SlackNotifyKind.CHAT, request);
  }

  @GetMapping("/room-slack-notify")
  public SlackNotifyResponse room() {
    return current(SlackNotifyKind.ROOM);
  }

  @PutMapping("/room-slack-notify")
  public SlackNotifyResponse changeRoom(@RequestBody SlackNotifyRequest request) {
    return change(SlackNotifyKind.ROOM, request);
  }

  @GetMapping("/join-slack-notify")
  public SlackNotifyResponse join() {
    return current(SlackNotifyKind.JOIN);
  }

  @PutMapping("/join-slack-notify")
  public SlackNotifyResponse changeJoin(@RequestBody SlackNotifyRequest request) {
    return change(SlackNotifyKind.JOIN, request);
  }

  private SlackNotifyResponse current(SlackNotifyKind kind) {
    return new SlackNotifyResponse(slackNotifyService.current(kind).enabled());
  }

  private SlackNotifyResponse change(SlackNotifyKind kind, SlackNotifyRequest request) {
    return new SlackNotifyResponse(
        slackNotifyService.change(kind, new ChangeSlackNotifyCommand(request.enabled())).enabled());
  }
}
