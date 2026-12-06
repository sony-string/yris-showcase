package com.yris.core.guide.service;

import com.yris.core.common.observability.RequestSignal;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;

/**
 * 「가이드 열람 가능 여부를 판정하지 못한 채 작품 목록이 나갔다」를 세는 관측점 (ARCH-FDH-27 LD-12).
 *
 * <p>판정하지 못한 작품은 화면에서 볼 수 있는 가이드가 있는 것처럼 열린다. 목록은 200으로 나가고 사용자에게는 오류가 아니라 <b>덜 막히는</b> 쪽으로만 어긋나므로,
 * 응답만으로는 장애가 보이지 않는다 — 이 지표가 그쪽을 센다.
 *
 * <p>태그 {@code reason}은 네 값이다: {@code dynamodb}(조회 실패)·{@code timeout}(대기 상한 초과)·{@code
 * unprocessed}(저장소가 일부 키를 처리하지 못함)·{@code over-limit}(작품이 한 콜의 키 한도를 넘음). {@code animeId}는 태그에 넣지
 * 않는다({@link GuideExposureSignal}과 같은 이유 — 카디널리티). 그 요청의 Datadog 요청 기록에는 원인과 작품 수를 표시한다({@link
 * RequestSignal}).
 */
final class GuideViewabilitySignal {

  /** 가이드 열람 가능 여부를 판정하지 못한 작품 목록 조회. 정상 상태의 기대값은 0이다. */
  static final String COUNTER = "yris.guide.viewability.unavailable";

  static final String REASON_DYNAMODB = "dynamodb";
  static final String REASON_TIMEOUT = "timeout";
  static final String REASON_UNPROCESSED = "unprocessed";
  static final String REASON_OVER_LIMIT = "over-limit";

  private GuideViewabilitySignal() {}

  static void increment(MeterRegistry meterRegistry, String reason, int animeCount) {
    Counter.builder(COUNTER).tag("reason", reason).register(meterRegistry).increment();
    RequestSignal.mark(COUNTER, "reason", reason, "anime_count", animeCount);
  }
}
