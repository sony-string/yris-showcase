package com.yris.cowatch.common.realtime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;

import jakarta.websocket.RemoteEndpoint;
import jakarta.websocket.SendHandler;
import jakarta.websocket.SendResult;
import jakarta.websocket.Session;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 소켓 하나의 비동기 쓰기 — 컨테이너 비동기 송신은 가짜다. 완료 알림을 테스트가 직접 부르거나(늦게 끝남) 거는 자리에서 부른다(곧바로 끝남). */
class AsyncSocketWriterTest {

  private final RemoteEndpoint.Async remote = mock(RemoteEndpoint.Async.class);
  private final List<String> sent = new CopyOnWriteArrayList<>();
  private final List<SendHandler> pending = new ArrayList<>();
  private final List<String> written = new CopyOnWriteArrayList<>();
  private final AtomicInteger overflows = new AtomicInteger();
  private final AtomicInteger failures = new AtomicInteger();
  private final AtomicInteger timeouts = new AtomicInteger();

  private final AsyncSocketWriter.Listener listener =
      new AsyncSocketWriter.Listener() {
        @Override
        public void written(String text) {
          written.add(text);
        }

        @Override
        public void overflowed() {
          overflows.incrementAndGet();
        }

        @Override
        public void timedOut() {
          timeouts.incrementAndGet();
        }

        @Override
        public void failed() {
          failures.incrementAndGet();
        }
      };

  private static SendResult ok() {
    return new SendResult((Session) null);
  }

  /** 걸린 쓰기는 테스트가 끝낼 때까지 진행 중으로 남는다. */
  private AsyncSocketWriter delayed(long bufferLimit) {
    doAnswer(
            invocation -> {
              sent.add(invocation.getArgument(0));
              pending.add(invocation.getArgument(1));
              return null;
            })
        .when(remote)
        .sendText(anyString(), any(SendHandler.class));
    return new AsyncSocketWriter(remote, bufferLimit, listener);
  }

  private void completeNext(SendResult result) {
    pending.removeFirst().onResult(result);
  }

  @Test
  @DisplayName("진행 중 쓰기는 하나다 — 넣은 순서대로, 앞 쓰기가 끝나야 다음 것을 건다")
  void writesOneAtATimeInOrder() {
    AsyncSocketWriter writer = delayed(1_000_000);

    writer.enqueue("a");
    writer.enqueue("b");
    writer.enqueue("c");
    assertThat(sent).containsExactly("a");

    completeNext(ok());
    assertThat(sent).containsExactly("a", "b");
    completeNext(ok());
    completeNext(ok());

    assertThat(sent).containsExactly("a", "b", "c");
    assertThat(written).containsExactly("a", "b", "c");
    assertThat(writer.inFlightSinceNanos()).isEqualTo(-1);
  }

  @Test
  @DisplayName("쓰기가 거는 자리에서 곧바로 끝나도 되부르지 않고 이어 쓴다 — 10만 건도 스택이 넘치지 않는다")
  void continuesInlineCompletionsWithoutRecursion() {
    doAnswer(
            invocation -> {
              sent.add(invocation.getArgument(0));
              ((SendHandler) invocation.getArgument(1)).onResult(ok());
              return null;
            })
        .when(remote)
        .sendText(anyString(), any(SendHandler.class));
    AsyncSocketWriter writer = new AsyncSocketWriter(remote, Long.MAX_VALUE, listener);
    AsyncSocketWriter blocked = delayed(Long.MAX_VALUE);
    // 첫 쓰기를 늦게 끝나게 해 뒤의 것이 쌓인 뒤 한꺼번에 곧바로 끝나는 경우를 만든다.
    blocked.enqueue("first");
    for (int i = 0; i < 100_000; i++) {
      blocked.enqueue("m" + i);
    }
    doAnswer(
            invocation -> {
              sent.add(invocation.getArgument(0));
              ((SendHandler) invocation.getArgument(1)).onResult(ok());
              return null;
            })
        .when(remote)
        .sendText(anyString(), any(SendHandler.class));

    completeNext(ok());
    writer.enqueue("other");

    assertThat(written).hasSize(100_002);
    assertThat(written.get(1)).isEqualTo("m0");
    assertThat(written.get(100_000)).isEqualTo("m99999");
  }

  @Test
  @DisplayName("진행 중 쓰기 뒤에 밀린 바이트가 상한을 넘으면 한 번 알리고 멈춘다 — 진행 중인 것은 세지 않고, 뒤에 넣는 것은 버린다")
  void stopsOnOverflow() {
    AsyncSocketWriter writer = delayed(10);

    writer.enqueue("123456");
    writer.enqueue("가나다");
    assertThat(overflows).hasValue(0);
    writer.enqueue("xy");
    writer.enqueue("z");
    completeNext(ok());

    assertThat(overflows).hasValue(1);
    assertThat(sent).containsExactly("123456");
    assertThat(written).containsExactly("123456");
  }

  @Test
  @DisplayName("진행 중 쓰기가 없으면 상한보다 큰 메시지 하나도 넘침이 아니다 — 곧바로 쓰기를 시작한다")
  void sendsSingleMessageLargerThanLimit() {
    AsyncSocketWriter writer = delayed(10);

    writer.enqueue("x".repeat(300));
    completeNext(ok());

    assertThat(overflows).hasValue(0);
    assertThat(written).containsExactly("x".repeat(300));
  }

  @Test
  @DisplayName("컨테이너 비동기 송신 제한을 넘긴 실패는 시간 초과로, 그 밖의 실패와 가르어 알린다")
  void reportsTimeoutSeparately() {
    AsyncSocketWriter writer = delayed(1_000_000);

    writer.enqueue("a");
    completeNext(
        new SendResult((Session) null, new java.net.SocketTimeoutException("send timeout")));

    assertThat(timeouts).hasValue(1);
    assertThat(failures).hasValue(0);
  }

  @Test
  @DisplayName("쓰기가 실패하면 알리고 멈춘다 — 대기 중인 것을 걸지 않는다")
  void stopsOnFailure() {
    AsyncSocketWriter writer = delayed(1_000_000);

    writer.enqueue("a");
    writer.enqueue("b");
    completeNext(new SendResult((Session) null, new IOException("broken")));
    writer.enqueue("c");

    assertThat(failures).hasValue(1);
    assertThat(timeouts).hasValue(0);
    assertThat(sent).containsExactly("a");
    assertThat(written).isEmpty();
  }

  @Test
  @DisplayName("컨테이너가 쓰기를 받지 않으면(닫힌 세션) 실패로 알리고 멈춘다")
  void stopsWhenContainerRefuses() {
    doThrow(new IllegalStateException("closed"))
        .when(remote)
        .sendText(anyString(), any(SendHandler.class));
    AsyncSocketWriter writer = new AsyncSocketWriter(remote, 1_000_000, listener);

    writer.enqueue("a");
    writer.enqueue("b");

    assertThat(failures).hasValue(1);
    assertThat(writer.inFlightSinceNanos()).isEqualTo(-1);
  }

  @Test
  @DisplayName("닫기는 넣어 둔 것을 다 쓴 뒤에 한다 — 쓸 것이 없으면 곧바로 한다")
  void closesAfterPendingWrites() {
    AsyncSocketWriter writer = delayed(1_000_000);
    AtomicInteger closes = new AtomicInteger();

    writer.enqueue("error-frame");
    writer.closeAfterWrites(closes::incrementAndGet);
    assertThat(closes).hasValue(0);
    completeNext(ok());
    assertThat(closes).hasValue(1);
    assertThat(written).containsExactly("error-frame");

    writer.closeAfterWrites(closes::incrementAndGet);
    assertThat(closes).hasValue(2);
  }

  @Test
  @DisplayName("진행 중 쓰기가 있으면 그 시작 때를, 없거나 멈췄으면 -1을 알린다")
  void reportsInFlightStart() {
    AsyncSocketWriter writer = delayed(1_000_000);
    assertThat(writer.inFlightSinceNanos()).isEqualTo(-1);

    long before = System.nanoTime();
    writer.enqueue("a");
    assertThat(writer.inFlightSinceNanos()).isGreaterThanOrEqualTo(before);

    writer.stop();
    assertThat(writer.inFlightSinceNanos()).isEqualTo(-1);
  }

  @Test
  @DisplayName("UTF-8 바이트 수 — 영문 1·한글 3·보충 문자 4")
  void countsUtf8Bytes() {
    assertThat(AsyncSocketWriter.utf8Length("ab")).isEqualTo(2);
    assertThat(AsyncSocketWriter.utf8Length("가")).isEqualTo(3);
    assertThat(AsyncSocketWriter.utf8Length("é")).isEqualTo(2);
    assertThat(AsyncSocketWriter.utf8Length("😀")).isEqualTo(4);
  }
}
