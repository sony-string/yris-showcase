package com.yris.cowatch.common.realtime;

import jakarta.servlet.ServletException;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.time.Duration;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.apache.catalina.connector.Request;
import org.apache.catalina.connector.Response;
import org.apache.catalina.valves.ValveBase;
import org.apache.coyote.ActionCode;
import org.apache.tomcat.util.net.ApplicationBufferHandler;

/**
 * 응답 뒤 요청 본문이 다 읽히지 않은 교환은 남은 본문을 잠깐만 기다리고, 그 안에 오지 않으면 남은 본문을 읽지 않고 연결을 닫는다.
 *
 * <p>Tomcat은 응답을 다 쓴 뒤 읽지 않은 요청 본문을 끝까지 읽어 버린다(503으로 닫을 때도 그렇다 — 클라이언트가 응답을 읽기 전에 연결이 끊기지 않게 하려는
 * 동작이다). 본문을 덜 보내고 멈춘 요청이면 그 읽기가 읽기 제한 시간까지 요청 스레드를 붙잡는다. 이 읽기는 필터 체인이 끝나 REST 동시 처리 허가를 돌려준 뒤에 돌기
 * 때문에, 거절한 요청이나 본문을 읽지 않고 끝나는 요청(인증 없는 401·GET·404·{@code /ws}·{@code /actuator/**}의 다른 메서드)에 본문을 덜
 * 보내면 상한을 비켜 요청 스레드를 다 채울 수 있다. 서블릿 API로는 이 읽기를 끌 수 없어(Tomcat은 413에서만 끄는 설정을 준다) 컨테이너 단계에서 끈다.
 *
 * <p>곧바로 닫지 않고 기다리는 까닭: 본문을 읽기 전에 401을 낸 정상 요청은 머리와 본문이 몇 ms 차이로 따로 도착할 수 있다(브라우저·프록시는 머리와 본문을 따로
 * 쓴다). 그런 연결을 닫으면 뒤늦게 온 본문 때문에 커널이 FIN 대신 RST를 보내고, 응답을 앱에 넘기기 전에 RST를 받은 클라이언트는 받아 둔 401까지 버릴 수 있다
 * — 웹이 토큰 갱신 흐름을 못 탄다. 게다가 스프링이 쓰는 응답은 본문을 쓰며 이미 커밋돼 있어 {@code Connection: close}를 실을 수 없다. 헤더 없이
 * 닫힌 keep-alive 연결로 ALB가 다음 요청을 보내는 경합이 남는다. 헤더를 실을 수 없으니 닫는 일을 드물게 만든다 — 정상 클라이언트의 본문은 기다리는 동안 오므로
 * 거의 닫히지 않는다.
 *
 * <p>본문이 없는 요청과 본문을 다 읽은 요청은 건드리지 않는다. 남은 본문은 {@link #REST_WAIT}까지 짧은 간격으로 비차단 확인을 되풀이하며 기다린다. 다 오면
 * Tomcat의 남은 본문 읽기가 기다리지 않고 끝나고 연결을 그대로 다시 쓴다. 버퍼에 본문 일부만 있으면 그 몫을 비차단으로 읽어 버려 다음 확인이 소켓을 다시 읽게
 * 한다(Tomcat은 버퍼가 비었을 때만 소켓을 더 읽는다). 길이를 모르는 본문(chunked)과 {@link #MAX_WAITED_REST}를 넘는 남은 본문은 기다리지
 * 않고 닫는다 — Tomcat의 비차단 확인 한 번은 읽기 버퍼만큼만 채우고, 지금 API 본문은 1KB 아래다.
 *
 * <p>상한까지 다 오지 않으면 닫는다. 그래서 본문을 덜 보낸 요청이 스레드를 붙잡는 시간은 요청마다 {@link #REST_WAIT}를 넘지 않는다. 닫은 뒤에 도착한
 * 바이트에는 여전히 RST가 나간다 — 상한보다 늦게 오는 본문은 메우지 않는다. 기다리는 동안 응답의 끝(chunked의 마지막 청크)은 아직 나가지 않으므로, 본문이 오지
 * 않는 요청은 응답이 그만큼 늦게 끝난다.
 *
 * <p>REST 동시 처리 상한이 {@link #CLOSE_WITHOUT_WAIT}를 단 교환은 기다리지 않고 곧바로 닫는다 — 상한에 걸려 거절한 요청과, 세지 않는
 * 경로({@code /ws}·{@code /actuator/**})의 GET 아닌 요청이다. 거절은 REST가 포화된 바로 그때 생기고 그 스레드는 실시간 몫에서 나오므로,
 * 기다리면 포화 때 실시간 몫을 기다림에 내준다. 거절 응답(503)은 Tomcat이 커밋할 때 {@code Connection: close}를 스스로 싣는다. 세지 않는
 * 경로의 GET 아닌 요청은 정상 클라이언트가 보내지 않는다(헬스 확인은 GET, 실시간 연결은 GET 업그레이드).
 */
final class UnreadBodyValve extends ValveBase {

  /**
   * 남은 본문을 기다리는 상한. 정상 클라이언트의 머리·본문 간격(몇 ms)을 넉넉히 덮으면서, 본문을 덜 보낸 요청 하나가 스레드를 쥐는 시간을 짧게 묶는 값이다 — 운영
   * 요청 스레드 200을 이 경로로 다 채우려면 초당 1,000건이 든다. 부하에 따라 바꿀 값이 아니라 설정으로 빼지 않는다.
   */
  static final Duration REST_WAIT = Duration.ofMillis(200);

  /** 비차단 확인 간격. */
  static final Duration POLL_INTERVAL = Duration.ofMillis(10);

  /** 기다려 읽는 남은 본문 상한 — Tomcat이 비차단으로 한 번 채우는 읽기 버퍼 몫. */
  static final int MAX_WAITED_REST = 8 * 1024;

  /** 이 요청 속성이 달린 교환은 남은 본문을 기다리지 않고 곧바로 닫는다. */
  static final String CLOSE_WITHOUT_WAIT = UnreadBodyValve.class.getName() + ".closeWithoutWait";

  private final long waitNanos;
  private final long pollMillis;

  UnreadBodyValve() {
    this(REST_WAIT, POLL_INTERVAL);
  }

  /** 시험이 기다림을 줄일 때만 쓴다. */
  UnreadBodyValve(Duration wait, Duration pollInterval) {
    super(true);
    this.waitNanos = wait.toNanos();
    this.pollMillis = pollInterval.toMillis();
  }

  @Override
  public void invoke(Request request, Response response) throws IOException, ServletException {
    getNext().invoke(request, response);
    if (request.isAsync() || bodyFullyRead(request)) {
      return;
    }
    if (request.getAttribute(CLOSE_WITHOUT_WAIT) == null && restArrives(request)) {
      return;
    }
    // 본문 읽기를 끄면 Tomcat이 이 교환을 오류로 표시한다 — 아직 보내지 않은 2xx·3xx 상태는 500으로 바뀌고, 바깥 단계가 오류 페이지(/error)를
    // 이어 붙인다. 그래서 응답을 먼저 보내 상태를 지키고, 앱이 오류 페이지를 따로 청하지 않았으면 보고된 오류로 넘긴다.
    boolean errorPagePending = response.isErrorReportRequired();
    if (!errorPagePending) {
      sendNow(response);
    }
    request.getCoyoteRequest().action(ActionCode.DISABLE_SWALLOW_INPUT, null);
    if (!errorPagePending) {
      response.setErrorReported();
    }
  }

  private static boolean bodyFullyRead(Request request) {
    AtomicBoolean fullyRead = new AtomicBoolean(true);
    request.getCoyoteRequest().action(ActionCode.REQUEST_BODY_FULLY_READ, fullyRead);
    return fullyRead.get();
  }

  /** 남은 본문이 상한 안에 다 오는지 — 비차단 확인을 되풀이하고, 버퍼에 일부만 있으면 그 몫을 읽어 버린다. 길이를 모르거나 남은 본문이 크면 기다리지 않는다. */
  private boolean restArrives(Request request) {
    org.apache.coyote.Request coyote = request.getCoyoteRequest();
    long length = coyote.getContentLengthLong();
    if (length < 0 || length - coyote.getBytesRead() > MAX_WAITED_REST) {
      return false;
    }
    long deadline = System.nanoTime() + waitNanos;
    while (true) {
      long remaining = length - coyote.getBytesRead();
      coyote.action(ActionCode.AVAILABLE, Boolean.TRUE);
      int buffered = coyote.getAvailable();
      if (buffered >= remaining) {
        return true;
      }
      if (buffered > 0) {
        if (!discardBuffered(coyote)) {
          return false;
        }
        continue;
      }
      if (System.nanoTime() >= deadline) {
        return false;
      }
      try {
        TimeUnit.MILLISECONDS.sleep(pollMillis);
      } catch (InterruptedException e) {
        Thread.currentThread().interrupt();
        return false;
      }
    }
  }

  /**
   * 버퍼에 와 있는 본문 몫을 읽어 버린다 — 버퍼에 있으니 기다리지 않는다. 클라이언트가 끊었거나 읽은 것이 없으면 false(되풀이가 헛돌지 않게 기다림을 멈춘다).
   */
  private static boolean discardBuffered(org.apache.coyote.Request coyote) {
    try {
      return coyote.doRead(new Discard()) > 0;
    } catch (IOException clientGone) {
      return false;
    }
  }

  /** 아직 보내지 않은 응답이면 닫는다는 헤더를 실어 지금 보낸다. */
  private static void sendNow(Response response) {
    if (!response.isCommitted()) {
      response.setHeader("Connection", "close");
    }
    try {
      response.flushBuffer();
    } catch (IOException clientGone) {
      // 클라이언트가 이미 끊었다 — 남은 본문 읽기만 끄면 된다.
    }
  }

  /** 버퍼에 와 있는 본문 몫을 받아 버린다. */
  private static final class Discard implements ApplicationBufferHandler {

    private ByteBuffer buffer = ApplicationBufferHandler.EMPTY_BUFFER;

    @Override
    public void setByteBuffer(ByteBuffer buffer) {
      this.buffer = buffer;
    }

    @Override
    public ByteBuffer getByteBuffer() {
      return buffer;
    }

    @Override
    public void expand(int size) {
      // 받아 버리기만 하므로 늘리지 않는다.
    }
  }
}
