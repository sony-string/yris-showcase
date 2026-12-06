package com.yris.cowatch.discord.service;

/** 디스코드 REST 호출 실패 — 2xx가 아닌 응답이거나 제한 시간 초과·연결 실패다. 메시지에 봇 토큰을 싣지 않는다. */
public class DiscordCallException extends RuntimeException {

  private final Integer status;

  DiscordCallException(Integer status, String cause) {
    super(cause);
    this.status = status;
  }

  /**
   * @return 응답 상태 코드 — 응답을 받지 못했으면 null
   */
  public Integer status() {
    return status;
  }

  /** 한도(429)·인증(401)·권한(403) — 같은 회차의 다음 호출도 같은 답을 받으므로 회차의 남은 일을 멈춘다. */
  boolean stopsRound() {
    return status != null && (status == 429 || status == 401 || status == 403);
  }
}
