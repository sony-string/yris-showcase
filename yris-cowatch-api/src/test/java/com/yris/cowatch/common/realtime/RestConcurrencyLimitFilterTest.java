package com.yris.cowatch.common.realtime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.yris.cowatch.common.exception.ServerBusyException;
import com.yris.cowatch.common.exception.YrisException;
import com.yris.cowatch.testsupport.CapturedLogs;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import jakarta.servlet.FilterChain;
import java.io.IOException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.web.servlet.HandlerExceptionResolver;
import org.springframework.web.servlet.ModelAndView;

class RestConcurrencyLimitFilterTest {

  private final MeterRegistry meters = new SimpleMeterRegistry();
  private final MutableClock clock = new MutableClock(Instant.parse("2026-10-01T00:00:00Z"));
  private final List<Exception> resolved = new ArrayList<>();

  /** 공통 오류 처리기 자리 — 받은 예외를 적고 그 오류 종류의 상태를 쓴다. */
  private final HandlerExceptionResolver errors =
      (request, response, handler, exception) -> {
        resolved.add(exception);
        response.setStatus(((YrisException) exception).errorCode().status().value());
        return new ModelAndView();
      };

  private RestConcurrencyLimitFilter filter;

  @BeforeEach
  void setUp() {
    filter = new RestConcurrencyLimitFilter(1, errors, meters, clock);
  }

  private static MockHttpServletRequest request(String path) {
    MockHttpServletRequest request = new MockHttpServletRequest("POST", path);
    request.setServletPath(path);
    return request;
  }

  private double inFlight() {
    return meters.get(RestConcurrencyLimitFilter.IN_FLIGHT).gauge().value();
  }

  private double rejected() {
    return meters.get(RestConcurrencyLimitFilter.REJECTED).counter().count();
  }

  /** 허가 하나를 쥔 채로 안쪽 동작을 돌린다 — 상한 1이라 그동안 세는 요청은 모두 넘친다. */
  private void whileFull(FilterChain inside) throws Exception {
    filter.doFilter(request("/v1/rooms"), new MockHttpServletResponse(), inside);
  }

  @Test
  @DisplayName("상한이 찬 동안 새 REST 요청은 체인을 타지 않고 server-busy로 공통 오류 처리기에 넘어가며, 끝나면 허가가 돌아온다")
  void rejectsWhenFullAndReleasesAfter() throws Exception {
    AtomicInteger reached = new AtomicInteger();
    MockHttpServletResponse overflow = new MockHttpServletResponse();

    whileFull(
        (req, res) -> {
          assertThat(inFlight()).isEqualTo(1);
          filter.doFilter(
              request("/v1/rooms/r1/join"), overflow, (r, s) -> reached.incrementAndGet());
        });

    assertThat(reached).hasValue(0);
    assertThat(overflow.getStatus()).isEqualTo(503);
    assertThat(resolved).singleElement().isInstanceOf(ServerBusyException.class);
    assertThat(rejected()).isEqualTo(1);
    assertThat(inFlight()).isZero();
    filter.doFilter(
        request("/v1/rooms"), new MockHttpServletResponse(), (r, s) -> reached.incrementAndGet());
    assertThat(reached).hasValue(1);
  }

  @Test
  @DisplayName("체인이 런타임 예외·IO 예외로 끝나도 허가를 돌려준다")
  void releasesOnException() throws Exception {
    assertThatThrownBy(
            () ->
                filter.doFilter(
                    request("/v1/rooms"),
                    new MockHttpServletResponse(),
                    (req, res) -> {
                      throw new IllegalStateException("boom");
                    }))
        .isInstanceOf(IllegalStateException.class);
    assertThat(inFlight()).isZero();

    assertThatThrownBy(
            () ->
                filter.doFilter(
                    request("/v1/rooms"),
                    new MockHttpServletResponse(),
                    (req, res) -> {
                      throw new IOException("client gone");
                    }))
        .isInstanceOf(IOException.class);
    assertThat(inFlight()).isZero();

    AtomicInteger reached = new AtomicInteger();
    filter.doFilter(
        request("/v1/rooms"), new MockHttpServletResponse(), (r, s) -> reached.incrementAndGet());
    assertThat(reached).hasValue(1);
    assertThat(rejected()).isZero();
  }

  @Test
  @DisplayName("거절한 요청과 세지 않는 경로의 GET 아닌 요청에만 남은 본문을 기다리지 말고 닫으라는 표시를 단다")
  void marksExchangesToCloseWithoutWaiting() throws Exception {
    MockHttpServletRequest admitted = request("/v1/rooms");
    MockHttpServletRequest overflow = request("/v1/rooms/r1/join");
    MockHttpServletRequest healthPost = request("/actuator/health");
    MockHttpServletRequest healthGet = request("/actuator/health");
    healthGet.setMethod("GET");
    MockHttpServletRequest realtimePost = request("/ws");

    filter.doFilter(
        admitted,
        new MockHttpServletResponse(),
        (req, res) -> {
          for (MockHttpServletRequest inner :
              List.of(overflow, healthPost, healthGet, realtimePost)) {
            filter.doFilter(inner, new MockHttpServletResponse(), (r, s) -> {});
          }
        });

    assertThat(admitted.getAttribute(UnreadBodyValve.CLOSE_WITHOUT_WAIT)).isNull();
    assertThat(healthGet.getAttribute(UnreadBodyValve.CLOSE_WITHOUT_WAIT)).isNull();
    assertThat(
            List.of(overflow, healthPost, realtimePost).stream()
                .map(marked -> marked.getAttribute(UnreadBodyValve.CLOSE_WITHOUT_WAIT))
                .toList())
        .containsOnly(Boolean.TRUE);
  }

  @ParameterizedTest(name = "{0}")
  @ValueSource(strings = {"/ws", "/actuator", "/actuator/health", "/actuator/health/liveness"})
  @DisplayName("WebSocket 연결 요청과 /actuator/**는 세지 않는다 — 상한이 찬 동안에도 통과하고 처리 중 수가 늘지 않는다")
  void uncountedPathsPassWhenFull(String path) throws Exception {
    AtomicInteger reached = new AtomicInteger();

    whileFull(
        (req, res) ->
            filter.doFilter(
                request(path),
                new MockHttpServletResponse(),
                (r, s) -> {
                  assertThat(inFlight()).isEqualTo(1);
                  reached.incrementAndGet();
                }));

    assertThat(reached).hasValue(1);
    assertThat(resolved).isEmpty();
    assertThat(rejected()).isZero();
  }

  @ParameterizedTest(name = "{0}")
  @ValueSource(strings = {"/wsx", "/ws/extra", "/actuatorx", "/v1/actuator/health"})
  @DisplayName("세지 않는 경로와 앞부분만 같은 경로는 센다")
  void lookalikePathsAreCounted(String path) throws Exception {
    whileFull(
        (req, res) -> filter.doFilter(request(path), new MockHttpServletResponse(), (r, s) -> {}));

    assertThat(resolved).singleElement().isInstanceOf(ServerBusyException.class);
  }

  @Test
  @DisplayName("경로는 정규화한 서블릿 경로로 본다 — 원문 경로가 /actuator/..로 시작해도 REST로 가면 센다")
  void judgesNormalizedPath() throws Exception {
    MockHttpServletRequest traversal = new MockHttpServletRequest("POST", "/actuator/../v1/rooms");
    traversal.setServletPath("/v1/rooms");

    whileFull(
        (req, res) -> filter.doFilter(traversal, new MockHttpServletResponse(), (r, s) -> {}));

    assertThat(resolved).singleElement().isInstanceOf(ServerBusyException.class);
  }

  @Test
  @DisplayName("공통 오류 처리기가 거절 예외를 처리하지 못하면 예외를 그대로 던져 빈 200으로 끝나지 않게 한다")
  void throwsWhenUnresolved() throws Exception {
    RestConcurrencyLimitFilter unresolved =
        new RestConcurrencyLimitFilter(
            1, (request, response, handler, exception) -> null, new SimpleMeterRegistry(), clock);

    unresolved.doFilter(
        request("/v1/rooms"),
        new MockHttpServletResponse(),
        (req, res) ->
            assertThatThrownBy(
                    () ->
                        unresolved.doFilter(
                            request("/v1/rooms"), new MockHttpServletResponse(), (r, s) -> {}))
                .isInstanceOf(ServerBusyException.class));
  }

  @Test
  @DisplayName("거절이 있던 1분이 지나면 다음 요청이 WARN web.busy 한 줄에 그 1분의 거절 수를 싣고, 거절이 없던 1분은 남기지 않는다")
  void logsRejectedCountPerMinute() throws Exception {
    try (CapturedLogs logs = CapturedLogs.of(RestConcurrencyLimitFilter.class)) {
      whileFull(
          (req, res) -> {
            for (int i = 0; i < 3; i++) {
              filter.doFilter(request("/v1/rooms"), new MockHttpServletResponse(), (r, s) -> {});
            }
          });
      assertThat(logs.events()).isEmpty();

      clock.advance(Duration.ofSeconds(59));
      whileFull(
          (req, res) ->
              filter.doFilter(request("/v1/rooms"), new MockHttpServletResponse(), (r, s) -> {}));
      assertThat(logs.events()).isEmpty();

      clock.advance(Duration.ofSeconds(1));
      filter.doFilter(request("/actuator/health"), new MockHttpServletResponse(), (r, s) -> {});
      assertThat(logs.events())
          .singleElement()
          .satisfies(
              event -> {
                assertThat(event.level()).isEqualTo("WARN");
                assertThat(event.message()).isEqualTo("web.busy");
                assertThat(event.keyValues())
                    .containsEntry("rejected", 4L)
                    .containsEntry("limit", 1);
              });

      clock.advance(Duration.ofMinutes(2));
      filter.doFilter(request("/v1/rooms"), new MockHttpServletResponse(), (r, s) -> {});
      assertThat(logs.events()).hasSize(1);
      assertThat(rejected()).isEqualTo(4);
    }
  }

  /** 테스트가 옮기는 시계. */
  private static final class MutableClock extends Clock {

    private Instant now;

    MutableClock(Instant now) {
      this.now = now;
    }

    void advance(Duration duration) {
      now = now.plus(duration);
    }

    @Override
    public ZoneId getZone() {
      return ZoneOffset.UTC;
    }

    @Override
    public Clock withZone(ZoneId zone) {
      return this;
    }

    @Override
    public Instant instant() {
      return now;
    }
  }
}
