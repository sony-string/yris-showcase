package com.yris.cowatch.common.realtime;

import org.springframework.boot.web.server.context.WebServerApplicationContext;

/**
 * 실시간 수명 빈의 끄는 순서(phase). 큰 값이 먼저 멈춘다.
 *
 * <p>웹 요청 마무리(2147482623) → 연결 나눠 닫기({@link #DRAIN}) → 서버 간 브리지·접속 상태 정지(이 둘 사이) → 웹 서버
 * 정지(2147481599) → 실시간 실행기({@link #EXECUTORS}) 순이다. 실행기는 나눠 닫기가 닫기 작업을 맡기는 곳이라 그보다 늦게 멈춰야 하고, 남은
 * 연결은 스프링이 1001로 닫는다.
 */
public final class RealtimeLifecycle {

  /** 연결 나눠 닫기 — 웹 요청 마무리 뒤, 웹 서버 정지 전. */
  public static final int DRAIN = 2147482111;

  /** 실시간 전용 실행기(타이머·닫기·재투입·감사) — 웹 서버 정지 뒤, 방 기록 드레인 전. */
  public static final int EXECUTORS = WebServerApplicationContext.START_STOP_LIFECYCLE_PHASE - 512;

  private RealtimeLifecycle() {}
}
