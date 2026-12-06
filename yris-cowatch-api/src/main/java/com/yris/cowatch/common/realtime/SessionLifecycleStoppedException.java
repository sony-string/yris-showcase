package com.yris.cowatch.common.realtime;

import java.io.Serial;

/**
 * 종료 중이라 접속을 더하지 않는다 — 훅 구현(접속 상태)이 던진다. 데이터 접근 예외가 아니라 재시도하지 않는다.
 *
 * <p>구독 처리는 되돌리고 알림 없이 버린다(곧 나눠 닫기가 1012로 닫는다). 해제·끊김 훅에서 오면 지표·로그 없이 삼킨다.
 */
public class SessionLifecycleStoppedException extends RuntimeException {

  @Serial private static final long serialVersionUID = 1L;

  public SessionLifecycleStoppedException(String message) {
    super(message);
  }
}
