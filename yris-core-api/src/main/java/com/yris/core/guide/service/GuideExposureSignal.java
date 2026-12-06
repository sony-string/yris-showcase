package com.yris.core.guide.service;

import com.yris.core.common.observability.RequestSignal;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;

/**
 * 「게시본은 다 만들어졌는데 사용자 화면이 빈다」를 잡는 관측점 (SPEC-FDH-145-serving §2 빈 결과).
 *
 * <p>어드민이 작품을 등록하고 구성 단계를 빠뜨리면 파이프라인이 다 돌고 검수가 다 끝나도 그 작품의 가이드가 빈 채로 나간다. <strong>증상이 원인에서 멀리 떨어져
 * 나타나</strong> 조회 로그만으로는 「아직 안 만들어진 것」과 구분되지 않으므로, 이 지표가 유일한 감지 수단이다.
 *
 * <p><strong>레벨은 ERROR다</strong>({@code CurationI18nGateLeak}와 같은 판단). WARN은 자동 복구된 이상을 가리키는데, 이
 * 상태는 어드민이 구성을 반영해야만 사라진다.
 *
 * <p><strong>태그를 두지 않는다.</strong> {@code animeId}는 작품이 늘수록 값이 단조 증식해 시계열 카디널리티를 터뜨린다 — 어느 작품이 비었는지는
 * 지표가 아니라 ERROR 로그 본문과 그 요청의 Datadog 요청 기록 표시({@link RequestSignal} — 작품·시즌·회차)가 나른다. 지표는 발생 여부와
 * 추세만 본다.
 */
final class GuideExposureSignal {

  /** 노출 구성이 없어 게시본이 통째로 걸러진 조회. 정상 상태의 기대값은 0이다. */
  static final String COUNTER = "yris.guide.exposure.missing";

  private GuideExposureSignal() {}

  static void increment(MeterRegistry meterRegistry, long animeId, int season, int episode) {
    Counter.builder(COUNTER).register(meterRegistry).increment();
    RequestSignal.mark(COUNTER, "anime_id", animeId, "season", season, "episode", episode);
  }
}
