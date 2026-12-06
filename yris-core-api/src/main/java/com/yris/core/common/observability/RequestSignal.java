package com.yris.core.common.observability;

import io.opentelemetry.api.trace.Span;
import io.opentelemetry.context.Context;
import io.opentelemetry.context.ContextKey;

/**
 * 이상 신호가 난 요청의 Datadog 요청 기록(트레이스)에 표시를 단다.
 *
 * <p>이상 신호 카운터는 작품 ID 같은 값을 태그로 달지 못한다 — 값이 계속 늘어 시계열이 작품 수만큼 불어난다. 그래서 카운터 경보만으로는 «어느 작품 어느 화에서
 * 났는지»를 모르고, 그 값은 로그 본문에만 있다. 요청 기록의 태그는 지표와 달리 값이 많아도 비용이 늘지 않으므로 여기에 신호와 식별자(내부 ID·원인)를 달아 경보에서 그
 * 요청의 처리 과정까지 바로 가게 한다. Datadog 보관 규칙이 {@value #SIGNAL_TAG}가 붙은 요청을 전부 남긴다.
 *
 * <p>요청 단위(최상위) 기록에 단다 — 요청 목록에서 경로·응답 코드와 같은 줄에 보이게. 붙는 태그는 셋이다:
 *
 * <ul>
 *   <li>{@value #SIGNAL_TAG} — 신호 이름(카운터 이름). 보관 규칙이 이것으로 찾는다. 한 요청에서 신호가 둘 나면 나중 것이 남는다.
 *   <li>{@value #SIGNAL_FLAG_PREFIX}{@code <신호>} — 신호마다 따로 남는 표시(값은 원인, 원인이 없으면 {@code true}). 경보
 *       링크가 이것으로 찾는다 — 한 요청에 신호가 둘 나도 각자의 링크에 잡힌다.
 *   <li>{@code yris.<이름>} — 식별자({@code anime_id}·{@code season} 등). 내부 ID와 유한한 값만 싣는다 — 개인 정보와 저작
 *       텍스트는 싣지 않는다.
 * </ul>
 *
 * <p>트레이서는 이미지의 dd-java-agent가 넣고, 에이전트가 OpenTelemetry API를 자기 기록에 잇는다({@code
 * DD_TRACE_OTEL_ENABLED}). 에이전트가 없거나 그 설정이 꺼져 있으면(로컬·시험) 요청 기록이 없어 아무것도 하지 않는다. 표시를 달다 실패해도 요청으로
 * 번지지 않게 삼킨다 — 관측 때문에 응답이 깨지면 안 된다.
 */
public final class RequestSignal {

  /** 신호 이름이 실리는 태그 — Datadog 보관 규칙이 이 이름으로 찾는다. */
  public static final String SIGNAL_TAG = "yris.signal";

  /** 신호마다 따로 남는 표시의 접두 — 경보 링크가 {@code @yris.signals.guide_exposure_missing:*} 식으로 찾는다. */
  public static final String SIGNAL_FLAG_PREFIX = "yris.signals.";

  static final String CONTEXT_TAG_PREFIX = "yris.";

  /** Datadog 트레이서가 요청 단위(최상위) 기록을 내주는 컨텍스트 키 — Datadog의 OpenTelemetry 안내가 정한 이름이다. */
  static final ContextKey<Span> LOCAL_ROOT_SPAN =
      ContextKey.named("opentelemetry-traces-local-root-span");

  private RequestSignal() {}

  /**
   * 지금 처리 중인 요청에 신호를 표시한다.
   *
   * @param signal 신호 이름(카운터 이름과 같게 둔다)
   * @param context 이름·값 쌍 — {@code "anime_id", 3, "season", 4}. 값이 null인 쌍은 건너뛴다. 이름이 {@code
   *     reason}이면 신호별 표시의 값으로도 쓴다
   */
  public static void mark(String signal, Object... context) {
    try {
      mark(Context.current().get(LOCAL_ROOT_SPAN), signal, context);
    } catch (RuntimeException ignored) {
      // 관측 실패는 요청을 깨지 않는다.
    }
  }

  static void mark(Span root, String signal, Object... context) {
    if (root == null || !root.getSpanContext().isValid()) {
      return;
    }
    try {
      String reason = null;
      for (int i = 0; i + 1 < context.length; i += 2) {
        Object value = context[i + 1];
        if (value == null) {
          continue;
        }
        String name = String.valueOf(context[i]);
        if ("reason".equals(name)) {
          reason = value.toString();
        }
        if (value instanceof Long || value instanceof Integer) {
          root.setAttribute(CONTEXT_TAG_PREFIX + name, ((Number) value).longValue());
        } else {
          root.setAttribute(CONTEXT_TAG_PREFIX + name, value.toString());
        }
      }
      root.setAttribute(SIGNAL_TAG, signal);
      root.setAttribute(flagTag(signal), reason == null ? "true" : reason);
    } catch (RuntimeException ignored) {
      // 관측 실패는 요청을 깨지 않는다.
    }
  }

  /** {@code yris.guide.exposure.missing} → {@code yris.signals.guide_exposure_missing}. */
  public static String flagTag(String signal) {
    String bare = signal.startsWith(CONTEXT_TAG_PREFIX) ? signal.substring(5) : signal;
    return SIGNAL_FLAG_PREFIX + bare.replace('.', '_');
  }
}
