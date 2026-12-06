package com.yris.cowatch.room;

import com.yris.cowatch.common.record.RoomRecord;
import com.yris.cowatch.common.record.RoomRecordWriter;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;

/**
 * 테스트 전용 기록 종류 {@code TEST} — 기록 경로가 종류와 무관하게 도는지 본다. 실패 횟수·지연·막기를 테스트가 정한다.
 *
 * <p>종료 드레인 테스트가 새 컨텍스트에서도 같은 작성기를 쓰도록 상태를 정적으로 둔다. 테스트마다 {@link #reset()}을 부른다.
 */
@TestConfiguration(proxyBeanMethods = false)
public class TestRecords {

  /**
   * 테스트 기록.
   *
   * @param roomId 아무 방
   * @param note 구분용 문자열
   */
  public record TestRecord(String roomId, String note) implements RoomRecord {}

  static final List<String> WRITTEN = new CopyOnWriteArrayList<>();
  static final AtomicInteger FAILURES_LEFT = new AtomicInteger();
  static volatile Duration delay = Duration.ZERO;
  static volatile CountDownLatch gate = new CountDownLatch(0);
  static volatile CountDownLatch started = new CountDownLatch(1);

  static void reset() {
    WRITTEN.clear();
    FAILURES_LEFT.set(0);
    delay = Duration.ZERO;
    gate = new CountDownLatch(0);
    started = new CountDownLatch(1);
  }

  @Bean
  RoomRecordWriter<TestRecord> testRecordWriter() {
    return new RoomRecordWriter<>() {
      @Override
      public String type() {
        return "TEST";
      }

      @Override
      public Class<TestRecord> recordType() {
        return TestRecord.class;
      }

      @Override
      public void write(TestRecord record) {
        started.countDown();
        try {
          gate.await();
          if (!delay.isZero()) {
            Thread.sleep(delay.toMillis());
          }
        } catch (InterruptedException e) {
          Thread.currentThread().interrupt();
          throw new IllegalStateException("interrupted", e);
        }
        if (FAILURES_LEFT.getAndUpdate(n -> Math.max(0, n - 1)) > 0) {
          throw new IllegalStateException("injected write failure");
        }
        WRITTEN.add(record.note());
      }
    };
  }
}
