package com.yris.cowatch.discord.controller.external;

import com.yris.cowatch.discord.dto.api.external.response.DiscordResponse;
import com.yris.cowatch.discord.service.DiscordSettings;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/** 디스코드 서버 초대 링크 {@code GET /v1/discord}(SPEC-FDH-404) — 사이트 네비가 부른다. 인증 없음. */
@RestController
public class DiscordController {

  private final DiscordSettings settings;

  public DiscordController(DiscordSettings settings) {
    this.settings = settings;
  }

  /** 어드민이 바꾸면 곧바로 보이게 캐시하지 않는다. */
  @GetMapping("/v1/discord")
  public ResponseEntity<DiscordResponse> get() {
    return ResponseEntity.ok()
        .cacheControl(CacheControl.noStore())
        .body(new DiscordResponse(settings.inviteUrl()));
  }
}
