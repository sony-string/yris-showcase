package com.yris.cowatch.common.realtime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import org.apache.catalina.Valve;
import org.apache.catalina.connector.Request;
import org.apache.catalina.connector.Response;
import org.apache.coyote.ActionCode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;

class UnreadBodyValveTest {

  /** 시험은 기다림을 줄여 돈다 — 운영 값과 같은 구조(상한까지 짧은 간격으로 되풀이)다. */
  private static final Duration WAIT = Duration.ofMillis(60);

  private static final Duration POLL = Duration.ofMillis(5);

  private final Request request = mock(Request.class);
  private final Response response = mock(Response.class);
  private final org.apache.coyote.Request coyote = mock(org.apache.coyote.Request.class);
  private final Valve next = mock(Valve.class);
  private final UnreadBodyValve valve = new UnreadBodyValve(WAIT, POLL);

  @BeforeEach
  void setUp() {
    valve.setNext(next);
    when(request.getCoyoteRequest()).thenReturn(coyote);
  }

  @AfterEach
  void clearInterrupt() {
    Thread.interrupted();
  }

  private void bodyFullyRead(boolean fullyRead) {
    doAnswer(
            invocation -> {
              ((AtomicBoolean) invocation.getArgument(1)).set(fullyRead);
              return null;
            })
        .when(coyote)
        .action(eq(ActionCode.REQUEST_BODY_FULLY_READ), any());
  }

  /** 다 읽히지 않은 본문 — 길이, 앱이 읽은 바이트, 지금 버퍼에 있는 바이트, 버퍼가 빈 채 확인할 때마다 소켓에서 차례로 도착하는 몫(0은 아직 안 옴). */
  private final class Body {

    private long read;
    private int buffered;
    private boolean clientClosed;
    private final Deque<Integer> arrivals;

    Body(long length, long read, int buffered, List<Integer> arrivals) {
      this.read = read;
      this.buffered = buffered;
      this.arrivals = new ArrayDeque<>(arrivals);
      bodyFullyRead(false);
      when(coyote.getContentLengthLong()).thenReturn(length);
      when(coyote.getBytesRead()).thenAnswer(invocation -> this.read);
      doAnswer(
              invocation -> {
                if (this.buffered == 0 && !this.arrivals.isEmpty()) {
                  this.buffered = this.arrivals.poll();
                }
                return null;
              })
          .when(coyote)
          .action(ActionCode.AVAILABLE, Boolean.TRUE);
      when(coyote.getAvailable()).thenAnswer(invocation -> this.buffered);
      try {
        when(coyote.doRead(any()))
            .thenAnswer(
                invocation -> {
                  if (clientClosed) {
                    return -1;
                  }
                  int n = this.buffered;
                  this.read += n;
                  this.buffered = 0;
                  return n;
                });
      } catch (IOException e) {
        throw new IllegalStateException(e);
      }
    }
  }

  /** 다 읽히지 않았고 남은 본문이 오지 않는 교환 — 100바이트 가운데 1바이트만 와 있다. */
  private Body restNeverArrives() {
    return new Body(100, 0, 1, List.of());
  }

  private void verifyClosed() {
    verify(coyote).action(eq(ActionCode.DISABLE_SWALLOW_INPUT), isNull());
  }

  private void verifyKept() {
    verify(coyote, never()).action(eq(ActionCode.DISABLE_SWALLOW_INPUT), any());
    try {
      verify(response, never()).flushBuffer();
    } catch (IOException e) {
      throw new IllegalStateException(e);
    }
    verify(response, never()).setErrorReported();
  }

  @Test
  @DisplayName("본문이 없거나 다 읽은 교환은 건드리지 않는다 — 연결을 다시 쓴다")
  void leavesFullyReadExchanges() throws Exception {
    bodyFullyRead(true);

    valve.invoke(request, response);

    verify(next).invoke(request, response);
    verify(coyote, never()).action(eq(ActionCode.AVAILABLE), any());
    verifyKept();
  }

  @Test
  @DisplayName("남은 본문이 이미 버퍼에 와 있으면 확인 한 번으로 건드리지 않는다")
  void leavesExchangesWhoseRestIsBuffered() throws Exception {
    new Body(2, 0, 2, List.of());

    valve.invoke(request, response);

    verify(coyote).action(ActionCode.AVAILABLE, Boolean.TRUE);
    verifyKept();
  }

  @Test
  @DisplayName("남은 본문이 기다리는 동안 소켓에 도착하면 건드리지 않는다 — 확인을 되풀이한다")
  void waitsForRestToArrive() throws Exception {
    new Body(2, 0, 0, List.of(0, 0, 2));

    long started = System.nanoTime();
    valve.invoke(request, response);
    long elapsedMs = (System.nanoTime() - started) / 1_000_000;

    verify(coyote, times(3)).action(ActionCode.AVAILABLE, Boolean.TRUE);
    verifyKept();
    assertThat(elapsedMs).isLessThan(WAIT.toMillis());
  }

  @Test
  @DisplayName("버퍼에 본문 일부만 있으면 그 몫을 읽어 버려 다음 확인이 소켓을 다시 읽게 하고, 나머지가 오면 건드리지 않는다")
  void discardsBufferedPartThenWaits() throws Exception {
    Body body = new Body(3, 0, 1, List.of(2));

    valve.invoke(request, response);

    assertThat(body.read).isEqualTo(1);
    verifyKept();
  }

  @Test
  @DisplayName("앱이 본문 일부를 읽었으면 남은 길이로 견준다")
  void comparesWithUnreadLength() throws Exception {
    new Body(10, 8, 2, List.of());

    valve.invoke(request, response);

    verifyKept();
  }

  @Test
  @DisplayName(
      "상한까지 남은 본문이 다 오지 않으면, 보내지 않은 응답에 Connection: close를 실어 먼저 보낸 뒤 본문 읽기를 끄고 오류 페이지가 붙지 않게 보고된 오류로"
          + " 넘긴다")
  void closesAfterWaitWhenRestNeverArrives() throws Exception {
    restNeverArrives();

    long started = System.nanoTime();
    valve.invoke(request, response);
    long elapsedMs = (System.nanoTime() - started) / 1_000_000;

    assertThat(elapsedMs).isGreaterThanOrEqualTo(WAIT.toMillis());
    InOrder order = inOrder(next, response, coyote);
    order.verify(next).invoke(request, response);
    order.verify(response).setHeader("Connection", "close");
    order.verify(response).flushBuffer();
    order.verify(coyote).action(eq(ActionCode.DISABLE_SWALLOW_INPUT), isNull());
    order.verify(response).setErrorReported();
  }

  @Test
  @DisplayName("버퍼 몫을 읽다 클라이언트가 끊은 것을 보면 기다리지 않고 닫는다")
  void closesWhenClientClosedWhileDiscarding() throws Exception {
    Body body = new Body(100, 0, 1, List.of());
    body.clientClosed = true;

    long started = System.nanoTime();
    valve.invoke(request, response);

    assertThat((System.nanoTime() - started) / 1_000_000).isLessThan(WAIT.toMillis());
    verifyClosed();
  }

  @Test
  @DisplayName("길이를 모르는 본문(chunked)은 기다리지 않고 닫는다")
  void closesUnknownLengthWithoutWaiting() throws Exception {
    new Body(-1, 0, 0, List.of());

    valve.invoke(request, response);

    verify(coyote, never()).action(eq(ActionCode.AVAILABLE), any());
    verifyClosed();
  }

  @Test
  @DisplayName("읽기 버퍼 한 번 몫을 넘는 남은 본문은 기다리지 않고 닫는다")
  void closesLargeRestWithoutWaiting() throws Exception {
    new Body(UnreadBodyValve.MAX_WAITED_REST + 1L, 0, 0, List.of());

    valve.invoke(request, response);

    verify(coyote, never()).action(eq(ActionCode.AVAILABLE), any());
    verifyClosed();
  }

  @Test
  @DisplayName("곧바로 닫으라는 표시가 달린 교환(거절·세지 않는 경로의 GET 아닌 요청)은 기다리지 않고 닫는다")
  void closesMarkedExchangesWithoutWaiting() throws Exception {
    new Body(2, 0, 0, List.of(2));
    when(request.getAttribute(UnreadBodyValve.CLOSE_WITHOUT_WAIT)).thenReturn(Boolean.TRUE);

    valve.invoke(request, response);

    verify(coyote, never()).action(eq(ActionCode.AVAILABLE), any());
    verifyClosed();
  }

  @Test
  @DisplayName("기다리는 중 인터럽트되면 닫고 인터럽트 표시를 남긴다")
  void closesWhenInterrupted() throws Exception {
    restNeverArrives();
    Thread.currentThread().interrupt();

    valve.invoke(request, response);

    assertThat(Thread.currentThread().isInterrupted()).isTrue();
    verifyClosed();
  }

  @Test
  @DisplayName("이미 보낸 응답이면 헤더를 더하지 않고 본문 읽기만 끈다")
  void committedResponseGetsNoHeader() throws Exception {
    restNeverArrives();
    when(response.isCommitted()).thenReturn(true);

    valve.invoke(request, response);

    verify(response, never()).setHeader(anyString(), anyString());
    verifyClosed();
    verify(response).setErrorReported();
  }

  @Test
  @DisplayName("앱이 오류 페이지를 청한 교환은 응답을 먼저 보내지 않고 보고 표시도 하지 않는다 — 오류 페이지가 그대로 나간다")
  void keepsRequestedErrorPage() throws Exception {
    restNeverArrives();
    when(response.isErrorReportRequired()).thenReturn(true);

    valve.invoke(request, response);

    verify(response, never()).flushBuffer();
    verifyClosed();
    verify(response, never()).setErrorReported();
  }

  @Test
  @DisplayName("응답을 보내다 클라이언트가 끊겨도 본문 읽기는 끈다")
  void disablesSwallowWhenClientGone() throws Exception {
    restNeverArrives();
    doThrow(new IOException("client gone")).when(response).flushBuffer();

    valve.invoke(request, response);

    verifyClosed();
    verify(response).setErrorReported();
  }

  @Test
  @DisplayName("비동기 처리 중인 교환은 본문을 나중에 읽을 수 있어 건드리지 않는다")
  void leavesAsyncExchanges() throws Exception {
    when(request.isAsync()).thenReturn(true);

    valve.invoke(request, response);

    verify(coyote, never()).action(any(), any());
    verify(response, never()).flushBuffer();
  }
}
