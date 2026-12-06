package com.yris.core.common.observability;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;

import io.opentelemetry.api.trace.Span;
import io.opentelemetry.api.trace.SpanContext;
import io.opentelemetry.api.trace.TraceFlags;
import io.opentelemetry.api.trace.TraceState;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 이상 신호 요청 표시 — 어떤 태그가 붙는가, 그리고 어떤 경우에도 요청을 깨지 않는가.
 *
 * <p>표시가 빠지거나 이름이 바뀌어도 기동·응답은 그대로라, 드러나는 곳은 경보 링크를 눌렀을 때 요청 목록이 비는 것뿐이다. 그래서 붙는 이름을 못박는다. 실제 트레이서
 * 연결(에이전트가 이 컨텍스트 키로 요청 단위 기록을 내주는지)은 운영과 같은 dd-java-agent로 따로 확인했다.
 */
class RequestSignalTest {

  private final Span root = mock(Span.class);

  @BeforeEach
  void setUp() {
    given(root.getSpanContext())
        .willReturn(
            SpanContext.create(
                "0af7651916cd43dd8448eb211c80319c",
                "b7ad6b7169203331",
                TraceFlags.getSampled(),
                TraceState.getDefault()));
  }

  @Test
  @DisplayName("요청 기록에 신호 이름·신호별 표시·식별자를 단다 — 값이 null인 쌍은 건너뛴다")
  void marksRequestSpan() {
    RequestSignal.mark(
        root,
        "yris.guide.exposure.missing",
        "anime_id",
        3L,
        "season",
        4,
        "slug",
        null,
        "lang",
        "ko");

    then(root).should().setAttribute("yris.signal", "yris.guide.exposure.missing");
    then(root).should().setAttribute("yris.signals.guide_exposure_missing", "true");
    then(root).should().setAttribute("yris.anime_id", 3L);
    then(root).should().setAttribute("yris.season", 4L);
    then(root).should().setAttribute("yris.lang", "ko");
    then(root).should(never()).setAttribute(eq("yris.slug"), anyString());
  }

  @Test
  @DisplayName("원인이 있는 신호는 신호별 표시의 값이 원인이다")
  void flagCarriesReason() {
    RequestSignal.mark(root, "yris.guide.viewability.unavailable", "reason", "timeout");

    then(root).should().setAttribute("yris.signals.guide_viewability_unavailable", "timeout");
    then(root).should().setAttribute("yris.reason", "timeout");
  }

  @Test
  @DisplayName("신호별 표시 이름은 카운터 이름에서 yris.를 떼고 점을 밑줄로 바꾼다")
  void flagTagName() {
    assertThat(RequestSignal.flagTag("yris.curation.i18n.gate.leak"))
        .isEqualTo("yris.signals.curation_i18n_gate_leak");
  }

  @Test
  @DisplayName("요청 기록이 없으면(에이전트 없음·설정 꺼짐) 아무것도 하지 않는다")
  void doesNothingWithoutRequestSpan() {
    assertThatCode(() -> RequestSignal.mark((Span) null, "yris.probe")).doesNotThrowAnyException();
    assertThatCode(() -> RequestSignal.mark(Span.getInvalid(), "yris.probe"))
        .doesNotThrowAnyException();
    assertThatCode(() -> RequestSignal.mark("yris.probe", "anime_id", 1L))
        .doesNotThrowAnyException();
  }

  @Test
  @DisplayName("표시를 달다 실패해도 요청으로 번지지 않는다")
  void swallowsFailures() {
    willThrow(new IllegalStateException("span ended"))
        .given(root)
        .setAttribute(anyString(), anyString());

    assertThatCode(() -> RequestSignal.mark(root, "yris.probe")).doesNotThrowAnyException();
  }
}
