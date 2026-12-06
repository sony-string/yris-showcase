package com.yris.admin.cowatchbot.service;

/**
 * 도는 봇에 바꾼 설정을 언제 쓰는가(SD-5 · LD-15). 꺼진 봇에 보내도 거절하지 않고 감독에 그대로 넘긴다 — 감독이 메모리 설정만 바꾼다.
 *
 * <p>없거나 null 이면 감독이 {@link #NEXT_ROUND}로 쓴다(ARCH §5 ①).
 */
public enum ApplyMode {
  /** 지금 방이 끝난 뒤 다음 바퀴부터. */
  NEXT_ROUND,
  /** 지금 방을 놓고 바로 새 설정으로 새 방. */
  RESTART_NOW
}
