package com.yris.admin.audit.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.then;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.mock;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.yris.admin.audit.dto.interdomain.command.RecordAuditCommand;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessResourceFailureException;

/**
 * 기록이 실패해도 조작이 살아남는가.
 *
 * <p>호출부는 이미 커밋된 조작 뒤에 서 있다 — 여기서 예외가 새면 성공한 조작이 500으로 보고되고, 어드민은 되돌릴 수 없는 일을 다시 시도한다. 그래서 이 빈의 계약은
 * «실패를 삼킨다»이고, 삼킨 사실은 ERROR 로그가 경보 재료로 남긴다.
 */
class AuditRecorderTest {

  private final AuditLogWriter auditLogWriter = mock(AuditLogWriter.class);

  private final SimpleMeterRegistry meterRegistry = new SimpleMeterRegistry();

  private final AuditRecorder recorder = new AuditRecorder(auditLogWriter, meterRegistry);

  private final Logger recorderLogger = (Logger) LoggerFactory.getLogger(AuditRecorder.class);

  private final ListAppender<ILoggingEvent> recordedLogs = new ListAppender<>();

  @BeforeEach
  void captureRecorderLogs() {
    recordedLogs.start();
    recorderLogger.addAppender(recordedLogs);
  }

  @AfterEach
  void releaseRecorderLogs() {
    recorderLogger.detachAppender(recordedLogs);
    recordedLogs.stop();
  }

  @Test
  @DisplayName("이벤트를 쓰기 경계로 그대로 넘긴다")
  void handsTheEventToTheWriter() {
    RecordAuditCommand command = event();

    recorder.record(command);

    then(auditLogWriter).should().write(command);
  }

  /** admin DB 순단이 큐레이션 조작을 막지 못한다 — 두 축의 가용성이 묶이지 않는 것이 이 삼킴의 목적이다. */
  @Test
  @DisplayName("쓰기가 실패해도 호출부로 예외가 새지 않는다")
  void swallowsWriteFailure() {
    willThrow(new DataAccessResourceFailureException("admin DB unreachable"))
        .given(auditLogWriter)
        .write(any());

    assertThatCode(() -> recorder.record(event())).doesNotThrowAnyException();
  }

  /**
   * 삼킴이 곧 침묵이면 감사 축은 조용히 비어 간다.
   *
   * <p>이 경로에서 남는 흔적이 로그 한 줄뿐이라, 그 줄이 실제로 나가는지와 무엇이 실렸는지가 계약이다 — 경보는 심각도로 걸리고 사람은 동사·대상으로 «무엇이 안
   * 남았나»를 되짚는다. 예외까지 실려야 admin DB 순단인지 다른 원인인지가 갈린다.
   */
  @Test
  @DisplayName("삼킨 실패는 동사·대상을 실은 ERROR 로그로 드러난다")
  void reportsSwallowedFailureAsErrorLog() {
    willThrow(new DataAccessResourceFailureException("admin DB unreachable"))
        .given(auditLogWriter)
        .write(any());

    recorder.record(event());

    assertThat(recordedLogs.list)
        .singleElement()
        .satisfies(
            logged -> {
              assertThat(logged.getLevel()).isEqualTo(Level.ERROR);
              assertThat(logged.getFormattedMessage())
                  .contains("section.create")
                  .contains("admin-example")
                  .contains("curation_section");
              assertThat(logged.getThrowableProxy())
                  .as("원인 없이 심각도만 남으면 경보를 받고도 무엇이 끊겼는지 모른다")
                  .isNotNull();
            });
  }

  /** 로그만으로는 경보를 걸 수 없다 — 모니터가 이 카운터의 합으로 알린다(FDH-230 SPEC §6.4, 케이스 145). */
  @Test
  @DisplayName("삼킨 실패는 대상 종류 태그를 단 실패 카운터를 1 올린다")
  void countsSwallowedFailure() {
    willThrow(new DataAccessResourceFailureException("admin DB unreachable"))
        .given(auditLogWriter)
        .write(any());

    recorder.record(event());

    assertThat(
            meterRegistry
                .get(AuditRecorder.FAILURE_METER)
                .tag("target_type", "curation_section")
                .counter()
                .count())
        .isEqualTo(1.0);
  }

  /** 성공한 기록까지 경보 재료를 남기면 ERROR가 «봐야 할 것»의 표지 구실을 잃는다. */
  @Test
  @DisplayName("기록이 성공하면 ERROR 로그를 남기지 않는다")
  void staysQuietOnSuccess() {
    recorder.record(event());

    assertThat(recordedLogs.list).isEmpty();
    assertThat(meterRegistry.find(AuditRecorder.FAILURE_METER).counter()).isNull();
  }

  private static RecordAuditCommand event() {
    return new RecordAuditCommand(
        "admin-example", "section.create", "curation_section", 12L, "입문용", Map.of());
  }
}
