package com.yris.core.curation.service;

import com.yris.core.common.observability.RequestSignal;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;

/**
 * 게시 i18n 게이트 누수 관측 규약의 단일 소유자 — 지표 문자열과 <strong>기록 방식의 근거</strong> 전부.
 *
 * <p>게시 i18n 완전성은 DB가 아니라 어드민 게시 게이트(FDH-56)가 진다. 그래서 서빙 쪽에는 게이트가 새는지 관측하는 자리만 있고, 그 자리가
 * <strong>둘</strong>이다 — 섹션 제목({@link MainBootstrapService})과 작품 제목({@link
 * CurationSectionItemsService}).
 *
 * <p>지표 이름·{@code reason} 값을 각 service가 따로 들면 한쪽만 규약을 지키는 상태가 조용히 성립한다: 이름이 갈리면 대시보드가 한쪽 관측점을 아예 못
 * 보고, {@code reason} 표기가 갈리면 같은 사건이 두 계열로 쪼개진다. 그래서 문자열의 소유를 여기 하나로 모은다.
 *
 * <p><strong>레벨은 WARN이 아니라 ERROR다.</strong> WARN은 자동 복구된 이상을 가리키는데, 게이트 누수는 복구되지 않은 데이터 결함이라 사람의
 * 대응(어드민에서 번역 채움 또는 게시 철회)이 있어야 사라진다.
 *
 * <p><strong>태그는 {@code reason}·{@code lang}뿐이다.</strong> {@code sectionId}·{@code animeId}·{@code
 * slug}는 어드민 편성이 쌓일수록 값이 단조 증식해 시계열 카디널리티를 터뜨린다. 어느 행이 샜는지는 지표가 아니라 ERROR 로그 본문과 그 요청의 Datadog 요청
 * 기록 표시({@link RequestSignal} — 요청 기록 태그는 값이 많아도 비용이 늘지 않는다)가 나른다 — 지표는 발생 여부와 추세만 본다. <strong>저작
 * 텍스트 원문은 로그에도 요청 기록에도 싣지 않는다</strong>(로그 반출 금지) — 식별에 필요한 것은 키뿐이다.
 */
final class CurationI18nGateLeak {

  /** 게시 게이트 누수 카운터. 정상 상태의 기대값은 0이다(알람 임계치는 전역 미결 소관). */
  static final String COUNTER = "yris.curation.i18n.gate.leak";

  /** 게시 섹션의 제목 번역이 요청 언어에 없다. */
  static final String REASON_SECTION_TITLE_MISSING = "section_title_translation_missing";

  /** 게시 작품의 제목 번역이 요청 언어에 없다. */
  static final String REASON_ANIME_TITLE_MISSING = "anime_title_translation_missing";

  private CurationI18nGateLeak() {}

  /** 누수 1건을 지표에 기록하고 그 요청에 표시한다. 어느 행이 샜는지는 호출자가 ERROR 로그로 남기고, 그 키를 {@code keys}(이름·값 쌍)로 넘긴다. */
  static void increment(MeterRegistry meterRegistry, String reason, String lang, Object... keys) {
    Counter.builder(COUNTER)
        .tag("reason", reason)
        .tag("lang", lang)
        .register(meterRegistry)
        .increment();
    Object[] context = new Object[keys.length + 4];
    context[0] = "reason";
    context[1] = reason;
    context[2] = "lang";
    context[3] = lang;
    System.arraycopy(keys, 0, context, 4, keys.length);
    RequestSignal.mark(COUNTER, context);
  }
}
