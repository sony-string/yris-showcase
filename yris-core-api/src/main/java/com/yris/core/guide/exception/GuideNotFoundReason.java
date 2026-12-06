package com.yris.core.guide.exception;

/**
 * 가이드 404의 실제 사유 — <b>서버 로그 전용</b>이다 (SPEC-FDH-7-serving §3.3).
 *
 * <p>응답에는 어떤 형태로도 싣지 않는다. 응답은 사유와 무관하게 {@link GuideNotFoundException} 하나가 만든다.
 */
public enum GuideNotFoundReason {
  ANIME_NOT_FOUND,
  ANIME_CLOSED,
  EPISODE_CLOSED,
  EPISODE_NOT_FOUND,
  NEVER_PUBLISHED
}
