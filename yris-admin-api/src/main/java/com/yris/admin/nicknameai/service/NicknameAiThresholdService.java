package com.yris.admin.nicknameai.service;

import com.yris.admin.audit.dto.interdomain.command.RecordAuditCommand;
import com.yris.admin.audit.service.AuditLogWriter;
import com.yris.admin.audit.service.AuditRecorder;
import com.yris.admin.nicknameai.dto.interdomain.command.ChangeNicknameAiThresholdsCommand;
import com.yris.admin.nicknameai.dto.interdomain.result.NicknameAiThresholdsResult;
import com.yris.admin.nicknameai.dto.interdomain.result.NicknameAiThresholdsResult.Threshold;
import com.yris.admin.nicknameai.exception.NicknameAiException;
import com.yris.admin.nicknameai.service.NicknameAiThresholdRequestValidator.ValidatedThresholds;
import com.yris.admin.nicknameai.service.NicknameAiThresholdStore.Stored;
import io.micrometer.core.instrument.MeterRegistry;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 닉네임 AI 질문별 차단 기준값 — 조회와 변경. core-api 는 Redis 를 읽어 판정하고 어드민은 쓰기만 한다.
 *
 * <p><strong>변경 순서</strong>: 본문 검사(400) → Redis 에서 지금 값 읽기 → admin 트랜잭션 시작 → 기록 INSERT → Redis
 * {@code HSET} → admin 커밋.
 *
 * <ul>
 *   <li>기록 INSERT 가 실패하면 Redis 를 건드리지 않는다 — 기록 없는 변경이 생기지 않는다(503).
 *   <li>{@code HSET}이 실패하면 트랜잭션이 롤백돼 기록도 사라진다 — 일어나지 않은 변경의 기록이 남지 않는다(503).
 *   <li>남는 틈은 {@code HSET} 뒤 admin 커밋 실패 하나다({@code NicknameReviewWriter}의 core 커밋 뒤 admin 커밋 실패와
 *       같은 모양). 바뀐 값은 core-api 가 이미 읽을 수 있어 되돌리지 않고 200 을 주며, ERROR 로그와 카운터 {@value
 *       AuditRecorder#FAILURE_METER}(태그 {@code target_type=nickname_ai})를 올린다.
 * </ul>
 *
 * <p>기록을 {@link AuditRecorder}(커밋 뒤 best-effort)로 남기지 않는 이유: 이 값은 회원 닉네임을 막는 기준이라 «누가 언제 바꿨나»가 빠진
 * 변경이 회원 관리의 닉네임 변경과 같은 무게다 — 기록이 안 되면 변경도 하지 않는다. 기록 행을 트랜잭션으로 먼저 넣어 두고 Redis 를 쓰는 것이 그 순서를 지키는
 * 유일한 방법이다(Redis 쪽에는 되돌릴 트랜잭션이 없다).
 *
 * <p>동시에 둘이 저장하면 나중 {@code HSET}이 이긴다. 기록의 {@code from}은 각자 읽은 값이라 앞 저장을 건너뛰어 보일 수 있다 — 어드민 몇 명이
 * 드물게 바꾸는 값이라 잠그지 않는다.
 */
@Service
public class NicknameAiThresholdService {

  private static final Logger LOG = LoggerFactory.getLogger(NicknameAiThresholdService.class);

  private final NicknameAiThresholdStore store;
  private final AuditLogWriter auditLogWriter;
  private final MeterRegistry meterRegistry;
  private final Clock clock;
  private final TransactionTemplate adminTransaction;
  private final BigDecimal defaultValue;

  /**
   * @param defaultThreshold 설정되지 않은 칸의 값. core-api 의 {@code yris.users.nickname-ai.threshold}와 같아야
   *     한다 — 0~1 밖이거나 끝자리 0 을 지운 뒤 소수 셋째 자리 이상이면 기동을 깨뜨린다(화면에서 적을 수 없는 값이 기본값이면 화면과 판정이 갈린다)
   */
  public NicknameAiThresholdService(
      NicknameAiThresholdStore store,
      AuditLogWriter auditLogWriter,
      MeterRegistry meterRegistry,
      Clock clock,
      @Qualifier("transactionManager") PlatformTransactionManager adminTransactionManager,
      // [비공개] 운영 값은 공개 저장소에서 제외
      @Value("${yris.admin.nickname-ai.default-threshold:0}") BigDecimal defaultThreshold) {
    if (!NicknameAiThresholdRequestValidator.acceptable(defaultThreshold)) {
      throw new IllegalArgumentException(
          "yris.admin.nickname-ai.default-threshold는 0~1, 소수 둘째 자리까지여야 합니다: " + defaultThreshold);
    }
    this.store = store;
    this.auditLogWriter = auditLogWriter;
    this.meterRegistry = meterRegistry;
    this.clock = clock;
    this.adminTransaction = new TransactionTemplate(adminTransactionManager);
    this.defaultValue = defaultThreshold.stripTrailingZeros();
  }

  /**
   * 지금 상태 — Redis 를 한 번 읽는다. 기록하지 않는다.
   *
   * @throws NicknameAiException Redis 에 닿지 못하면 {@code upstream-unavailable}
   */
  public NicknameAiThresholdsResult current() {
    Stored stored = store.read();
    return new NicknameAiThresholdsResult(
        threshold(stored.inappropriate()),
        threshold(stored.political()),
        threshold(stored.impersonation()),
        defaultValue,
        stored.updatedAt(),
        stored.updatedBy());
  }

  /**
   * 세 값을 한꺼번에 바꾼다 — 응답은 쓴 뒤의 상태다(셋 다 설정됨). 같은 값이어도 저장하고 기록한다.
   *
   * @throws NicknameAiException 본문 위반 400 {@code invalid-request}(아무것도 읽거나 쓰지 않는다), Redis 실패 503
   *     {@code upstream-unavailable}(기록 없음)
   */
  public NicknameAiThresholdsResult change(ChangeNicknameAiThresholdsCommand command) {
    ValidatedThresholds next = NicknameAiThresholdRequestValidator.validate(command);
    Stored before = store.read();
    Instant updatedAt = clock.instant();

    AtomicBoolean written = new AtomicBoolean(false);
    try {
      adminTransaction.executeWithoutResult(
          status -> {
            // IDENTITY 키라 INSERT 가 여기서 바로 나간다 — admin DB 가 없으면 Redis 에 닿기 전에 끊긴다.
            auditLogWriter.write(
                new RecordAuditCommand(
                    next.actorName(),
                    NicknameAiAuditActions.ACTION_THRESHOLDS_UPDATE,
                    NicknameAiAuditActions.TARGET_TYPE,
                    null,
                    NicknameAiAuditActions.THRESHOLDS_TARGET_LABEL,
                    detail(before, next)));
            store.write(
                next.inappropriate(),
                next.political(),
                next.impersonation(),
                updatedAt,
                next.actorName());
            written.set(true);
          });
    } catch (RuntimeException exception) {
      if (!written.get()) {
        throw exception;
      }
      // HSET 뒤 admin 커밋 실패 — 값은 바뀌었고 기록은 없다. 되돌릴 수 없으니 성공으로 답하고 알린다.
      LOG.error(
          "감사 기록 실패 — 닉네임 AI 기준값 변경은 유지된다. action={} actor={} exception={}",
          NicknameAiAuditActions.ACTION_THRESHOLDS_UPDATE,
          next.actorName(),
          exception.getClass().getName());
      meterRegistry
          .counter(AuditRecorder.FAILURE_METER, "target_type", NicknameAiAuditActions.TARGET_TYPE)
          .increment();
    }

    return new NicknameAiThresholdsResult(
        new Threshold(next.inappropriate(), true),
        new Threshold(next.political(), true),
        new Threshold(next.impersonation(), true),
        defaultValue,
        updatedAt,
        next.actorName());
  }

  private Threshold threshold(BigDecimal stored) {
    return stored == null ? new Threshold(defaultValue, false) : new Threshold(stored, true);
  }

  /**
   * 기록 행 {@code detail} — 키 순서는 {@code inappropriate}·{@code political}·{@code impersonation}이고 각각
   * {@code from}·{@code to}·{@code fromDefault}다. 값은 JSON 숫자다.
   */
  private Map<String, Object> detail(Stored before, ValidatedThresholds next) {
    Map<String, Object> detail = new LinkedHashMap<>();
    detail.put(
        NicknameAiThresholdStore.FIELD_INAPPROPRIATE,
        change(before.inappropriate(), next.inappropriate()));
    detail.put(
        NicknameAiThresholdStore.FIELD_POLITICAL, change(before.political(), next.political()));
    detail.put(
        NicknameAiThresholdStore.FIELD_IMPERSONATION,
        change(before.impersonation(), next.impersonation()));
    return detail;
  }

  private Map<String, Object> change(BigDecimal from, BigDecimal to) {
    Map<String, Object> change = new LinkedHashMap<>();
    change.put("from", from == null ? defaultValue : from);
    change.put("to", to);
    change.put("fromDefault", from == null);
    return change;
  }
}
