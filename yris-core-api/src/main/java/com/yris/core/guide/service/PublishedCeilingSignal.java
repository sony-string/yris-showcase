package com.yris.core.guide.service;

import com.yris.core.common.observability.RequestSignal;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;

/**
 * 회차 목록의 게시 상한을 비워서 내보낸 조회 (SPEC-FDH-112-web §2.11 4 · §3.8).
 *
 * <p>상한이 null이면 화면은 모든 후보를 「준비 중」으로 막는다. 목록은 200으로 나가니 사용자에게는 오류가 아니라 <b>덜 열리는</b> 쪽으로만 어긋나지만, 그
 * 원인이 게시 이력 없음(정상)인지 장애인지는 응답만으로 가를 수 없다 — 이 지표가 장애 쪽만 센다.
 *
 * <p>태그 {@code reason}은 두 값뿐이다: {@code dynamodb}(메타 조회 실패)·{@code axis}(상한이 회차 축 밖 — 게시본과 PG 축
 * 불일치). {@code animeId}는 태그에 넣지 않는다({@link GuideExposureSignal}과 같은 이유 — 카디널리티). 어느 작품인지는 WARN 로그와
 * 그 요청의 Datadog 요청 기록 표시({@link RequestSignal} — 원인·작품)가 나른다.
 */
final class PublishedCeilingSignal {

  /** 게시 상한을 null로 대신한 회차 목록 조회. 정상 상태의 기대값은 0이다. */
  static final String COUNTER = "yris.guide.ceiling.unavailable";

  static final String REASON_DYNAMODB = "dynamodb";
  static final String REASON_AXIS = "axis";

  private PublishedCeilingSignal() {}

  static void increment(MeterRegistry meterRegistry, String reason, long animeId) {
    Counter.builder(COUNTER).tag("reason", reason).register(meterRegistry).increment();
    RequestSignal.mark(COUNTER, "reason", reason, "anime_id", animeId);
  }
}
