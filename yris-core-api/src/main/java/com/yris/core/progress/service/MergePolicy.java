package com.yris.core.progress.service;

import java.time.Instant;

/**
 * 동기화 병합의 저장 시각 규칙 — 순수 함수 (FR-11 · §6 D-4 · 케이스 32).
 *
 * <p><b>채택 판정이 없다</b>(2026-07-25 개정): 두 축이 누적 이벤트 로그가 되면서 병합은 비교·채택이 아니라 <b>이벤트 합집합</b>이 됐다(§6
 * D-4). 로컬이 서버보다 오래된 항목도 그대로 이력에 남고, "축별 최신 채택"(D-31)은 저장이 아니라 파생 계층에서 성립한다. 남은 규칙은 시각 캡 하나다.
 */
final class MergePolicy {

  private MergePolicy() {}

  /**
   * 저장할 시각을 서버 현재 시각으로 캡한다 (§6 D-4 · ARCH §7 리스크).
   *
   * <p>시계가 미래로 틀어진 기기의 항목도 병합에는 정상 참여하되, 그 미래 시각이 저장돼 이후의 정상 갱신을 영구히 이기는 오염은 막는다. 항목을 제외하지 않는 것이
   * 요점이다 — 제외는 곧 유실이다(SC-2).
   */
  static Instant cap(Instant local, Instant now) {
    return local.isAfter(now) ? now : local;
  }
}
