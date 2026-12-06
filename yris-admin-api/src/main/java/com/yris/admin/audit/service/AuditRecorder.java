package com.yris.admin.audit.service;

import com.yris.admin.audit.dto.interdomain.command.RecordAuditCommand;
import io.micrometer.core.instrument.MeterRegistry;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.util.Assert;

/**
 * 어드민 조작 감사의 공통 기록기 — 이 슬라이스(큐레이션)가 세우고 후속 조작 스토리가 호출 한 줄로 확장한다.
 *
 * <p><strong>호출 지점은 조작이 커밋된 뒤다.</strong> 조작 트랜잭션 안에서 부르지 않는다 — 1차 기록 대상(큐레이션)이 core DB 조작이라 조작과 기록은
 * 서로 다른 DB이고, 두 DB를 한 트랜잭션에 묶는 지점을 만들지 않는다(크로스 DB 경계 규범). 조작이 실패·롤백되면 호출부가 여기까지 오지 않는 것이 규율이다 — 유령
 * 기록이 없다.
 *
 * <p><strong>best-effort다.</strong> 기록이 실패해도 조작 결과는 이미 커밋돼 있고 되돌리지 않는다 — 실패는 ERROR 로그로 드러내 관측 경보의
 * 재료로 남긴다. 감사 축에는 원자 요구가 없다: 게시 구성 축의 원자 기록은 core 쪽 반영 이력 표가 별도로 담보한다.
 *
 * <p>실패는 로그와 함께 카운터 {@value #FAILURE_METER}(태그 {@code target_type})를 1 올린다 — Datadog 모니터가 그 합이 0보다
 * 크면 알린다(FDH-230 SPEC §6.4, SD-14). 로그만으로는 경보를 걸 수 없다.
 */
@Service
@RequiredArgsConstructor
public class AuditRecorder {

  /** 감사 기록 실패 카운터 이름 — StatsD로 {@code yris.} 지표만 내보낸다. */
  public static final String FAILURE_METER = "yris.audit.record.failed";

  private static final Logger LOG = LoggerFactory.getLogger(AuditRecorder.class);

  private final AuditLogWriter auditLogWriter;
  private final MeterRegistry meterRegistry;

  /**
   * 이벤트 한 줄을 별도 트랜잭션으로 적는다. 실패를 삼키는 것이 계약이다 — 호출부는 실패를 알 필요가 없다.
   *
   * <p>활성 트랜잭션 안에서 부르면 시끄럽게 실패한다 — 조작 트랜잭션 안으로 옮겨 부르는 순간 «조작은 롤백됐는데 감사는 남는» 유령 기록 경로가 조용히 성립하기 때문에,
   * 그 오배선을 컴파일 다음으로 이른 자리에서 끊는다.
   */
  public void record(RecordAuditCommand command) {
    Assert.state(
        !TransactionSynchronizationManager.isActualTransactionActive(),
        "감사 기록은 조작 트랜잭션이 커밋된 뒤에 불러야 한다 — 안에서 부르면 유령 기록이 생긴다");
    try {
      auditLogWriter.write(command);
    } catch (RuntimeException exception) {
      LOG.error(
          "감사 기록 실패 — 조작은 유지된다. action={} actor={} targetType={} targetId={}",
          command.action(),
          command.actorName(),
          command.targetType(),
          command.targetId(),
          exception);
      meterRegistry
          .counter(FAILURE_METER, "target_type", String.valueOf(command.targetType()))
          .increment();
    }
  }
}
