package com.yris.cowatch.discord.service;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.util.StringUtils;
import org.springframework.validation.annotation.Validated;

/**
 * 디스코드 편성 이벤트 설정값 — {@code yris.discord.*}(SPEC-FDH-404 §3).
 *
 * @param botToken 봇 토큰(시크릿). 비면 맞추기 작업을 띄우지 않는다
 * @param guildId 디스코드 서버 ID. 비면 맞추기 작업을 띄우지 않는다
 * @param roomChannelId 공개방 생성 알림을 보낼 채널 ID. 비면(또는 토큰·서버 ID가 비면) 알림을 보내지 않는다
 * @param interval 맞추기 주기(앞 회차가 끝난 뒤부터 잰다). 첫 회차도 기동 뒤 이만큼 지나서다
 * @param lockTtl 잠금 수명 — 주기와 같게 둔다. 성공한 회차는 잠금을 풀지 않아 여러 대가 떠도 주기마다 한 번만 돈다
 * @param apiBaseUrl 디스코드 REST API 주소 — 테스트가 로컬 스텁 서버로 바꾼다
 */
@Validated
@ConfigurationProperties("yris.discord")
public record DiscordProperties(
    String botToken,
    String guildId,
    String roomChannelId,
    @NotNull Duration interval,
    @NotNull Duration lockTtl,
    @DefaultValue("https://discord.com/api/v10") @NotBlank String apiBaseUrl) {

  /** 토큰과 서버 ID가 모두 있는지. */
  boolean configured() {
    return StringUtils.hasText(botToken) && StringUtils.hasText(guildId);
  }

  /** 공개방 생성 알림을 보낼 수 있는지 — 토큰·서버 ID·채널 ID가 모두 있어야 한다. */
  boolean roomNoticeConfigured() {
    return configured() && StringUtils.hasText(roomChannelId);
  }

  /** 봇 토큰을 싣지 않는다. */
  @Override
  public String toString() {
    return "DiscordProperties[botToken="
        + (StringUtils.hasText(botToken) ? "***" : "")
        + ", guildId="
        + guildId
        + ", roomChannelId="
        + roomChannelId
        + ", interval="
        + interval
        + ", lockTtl="
        + lockTtl
        + ", apiBaseUrl="
        + apiBaseUrl
        + "]";
  }
}
