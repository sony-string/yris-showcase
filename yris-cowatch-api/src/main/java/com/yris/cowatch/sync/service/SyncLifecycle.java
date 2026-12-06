package com.yris.cowatch.sync.service;

import org.springframework.boot.web.server.context.WebServerApplicationContext;

/** 동기화 실행기의 수명 단계. */
final class SyncLifecycle {

  /**
   * 끄는 단계 — 접속 상태와 같은 자리(서버 간 브리지 뒤, 웹 서버 정지 앞). Redis 연결은 그 뒤 빈 소멸에서 닫히므로 진행 중 틱이 Redis를 쓸 수 있다.
   */
  static final int PHASE = WebServerApplicationContext.START_STOP_LIFECYCLE_PHASE + 256;

  private SyncLifecycle() {}
}
