package com.yris.admin.nicknameai.service;

import static com.yris.admin.nicknameai.service.NicknameAiAttemptLimitStore.MAX_MAX_REJECTIONS;
import static com.yris.admin.nicknameai.service.NicknameAiAttemptLimitStore.MAX_WINDOW_MINUTES;
import static com.yris.admin.nicknameai.service.NicknameAiAttemptLimitStore.MIN_MAX_REJECTIONS;
import static com.yris.admin.nicknameai.service.NicknameAiAttemptLimitStore.MIN_WINDOW_MINUTES;

import com.yris.admin.audit.dto.interdomain.command.RecordAuditCommand;
import com.yris.admin.audit.service.AuditLogWriter;
import com.yris.admin.audit.service.AuditRecorder;
import com.yris.admin.nicknameai.dto.interdomain.command.ChangeNicknameAiAttemptLimitCommand;
import com.yris.admin.nicknameai.dto.interdomain.result.NicknameAiAttemptLimitResult;
import com.yris.admin.nicknameai.dto.interdomain.result.NicknameAiAttemptLimitResult.DefaultValue;
import com.yris.admin.nicknameai.dto.interdomain.result.NicknameAiAttemptLimitResult.Setting;
import com.yris.admin.nicknameai.exception.NicknameAiException;
import com.yris.admin.nicknameai.service.NicknameAiAttemptLimitRequestValidator.ValidatedAttemptLimit;
import com.yris.admin.nicknameai.service.NicknameAiAttemptLimitStore.Stored;
import io.micrometer.core.instrument.MeterRegistry;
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
 * 닉네임 거절 시도 한도 — 조회와 변경. core-api 는 Redis 를 읽어 거절 횟수를 세고 어드민은 쓰기만 한다(ARCH-FDH-327 LD-5).
 *
 * <p><strong>변경 순서는 기준값과 같다</strong>({@link NicknameAiThresholdService}): 본문 검사(400) → Redis 에서 지금
 * 값 읽기 → admin 트랜잭션 시작 → 기록 INSERT → Redis {@code HSET} → admin 커밋. 기록 INSERT 가 실패하면 Redis 를 건드리지
 * 않고, {@code HSET}이 실패하면 기록이 롤백되며, {@code HSET} 뒤 admin 커밋 실패만 200 + ERROR 로그 + 카운터 {@value
 * AuditRecorder#FAILURE_METER}(태그 {@code target_type=nickname_ai})로 남는다.
 *
 * <p>기준값과 다른 해시·다른 동사를 쓴다 — 한쪽 저장이 다른 해시를 바꾸지 않는다. 동시에 둘이 저장하면 나중 {@code HSET}이 이긴다(잠그지 않는다).
 */
@Service
public class NicknameAiAttemptLimitService {

  private static final Logger LOG = LoggerFactory.getLogger(NicknameAiAttemptLimitService.class);

  private final NicknameAiAttemptLimitStore store;
  private final AuditLogWriter auditLogWriter;
  private final MeterRegistry meterRegistry;
  private final Clock clock;
  private final TransactionTemplate adminTransaction;
  private final DefaultValue defaultValue;

  /**
   * @param defaultMaxRejections 설정되지 않은 {@code maxRejections}의 값. core-api 의 {@code
   *     yris.users.nickname-ai.attempt-limit.max-rejections}와 같아야 한다 — 1~100 밖이면 기동을 깨뜨린다
   * @param defaultWindowMinutes 설정되지 않은 {@code windowMinutes}의 값. core-api 의 {@code
   *     yris.users.nickname-ai.attempt-limit.window-minutes}와 같아야 한다 — 1~1440 밖이면 기동을 깨뜨린다
   */
  public NicknameAiAttemptLimitService(
      NicknameAiAttemptLimitStore store,
      AuditLogWriter auditLogWriter,
      MeterRegistry meterRegistry,
      Clock clock,
      @Qualifier("transactionManager") PlatformTransactionManager adminTransactionManager,
      // [비공개] 운영 값은 공개 저장소에서 제외
      @Value("${yris.admin.nickname-ai.attempt-limit.default-max-rejections:0}")
          int defaultMaxRejections,
      // [비공개] 운영 값은 공개 저장소에서 제외
      @Value("${yris.admin.nickname-ai.attempt-limit.default-window-minutes:0}")
          int defaultWindowMinutes) {
    // 화면에서 적을 수 없는 값이 기본값이면 화면과 판정이 갈린다 — 본문 검사와 같은 범위로 막는다.
    requireRange(
        "yris.admin.nickname-ai.attempt-limit.default-max-rejections",
        defaultMaxRejections,
        MIN_MAX_REJECTIONS,
        MAX_MAX_REJECTIONS);
    requireRange(
        "yris.admin.nickname-ai.attempt-limit.default-window-minutes",
        defaultWindowMinutes,
        MIN_WINDOW_MINUTES,
        MAX_WINDOW_MINUTES);
    this.store = store;
    this.auditLogWriter = auditLogWriter;
    this.meterRegistry = meterRegistry;
    this.clock = clock;
    this.adminTransaction = new TransactionTemplate(adminTransactionManager);
    this.defaultValue = new DefaultValue(defaultMaxRejections, defaultWindowMinutes);
  }

  /**
   * 지금 상태 — Redis 를 한 번 읽는다. 기록하지 않는다.
   *
   * @throws NicknameAiException Redis 에 닿지 못하면 {@code upstream-unavailable}
   */
  public NicknameAiAttemptLimitResult current() {
    Stored stored = store.read();
    return new NicknameAiAttemptLimitResult(
        setting(stored.maxRejections(), defaultValue.maxRejections()),
        setting(stored.windowMinutes(), defaultValue.windowMinutes()),
        defaultValue,
        stored.updatedAt(),
        stored.updatedBy());
  }

  /**
   * 두 값을 한꺼번에 바꾼다 — 응답은 쓴 뒤의 상태다(둘 다 설정됨). 같은 값이어도 저장하고 기록한다.
   *
   * @throws NicknameAiException 본문 위반 400 {@code invalid-request}(아무것도 읽거나 쓰지 않는다), Redis 실패 503
   *     {@code upstream-unavailable}(기록 없음)
   */
  public NicknameAiAttemptLimitResult change(ChangeNicknameAiAttemptLimitCommand command) {
    ValidatedAttemptLimit next = NicknameAiAttemptLimitRequestValidator.validate(command);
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
                    NicknameAiAuditActions.ACTION_ATTEMPT_LIMIT_UPDATE,
                    NicknameAiAuditActions.TARGET_TYPE,
                    null,
                    NicknameAiAuditActions.ATTEMPT_LIMIT_TARGET_LABEL,
                    detail(before, next)));
            store.write(next.maxRejections(), next.windowMinutes(), updatedAt, next.actorName());
            written.set(true);
          });
    } catch (RuntimeException exception) {
      if (!written.get()) {
        throw exception;
      }
      // HSET 뒤 admin 커밋 실패 — 값은 바뀌었고 기록은 없다. 되돌릴 수 없으니 성공으로 답하고 알린다.
      LOG.error(
          "감사 기록 실패 — 닉네임 거절 시도 한도 변경은 유지된다. action={} actor={} exception={}",
          NicknameAiAuditActions.ACTION_ATTEMPT_LIMIT_UPDATE,
          next.actorName(),
          exception.getClass().getName());
      meterRegistry
          .counter(AuditRecorder.FAILURE_METER, "target_type", NicknameAiAuditActions.TARGET_TYPE)
          .increment();
    }

    return new NicknameAiAttemptLimitResult(
        new Setting(next.maxRejections(), true),
        new Setting(next.windowMinutes(), true),
        defaultValue,
        updatedAt,
        next.actorName());
  }

  private static Setting setting(Integer stored, int defaultValue) {
    return stored == null ? new Setting(defaultValue, false) : new Setting(stored, true);
  }

  /**
   * 기록 행 {@code detail} — 키 순서는 {@code maxRejections}·{@code windowMinutes}이고 각각 {@code
   * from}·{@code to}·{@code fromDefault}다. 값은 JSON 정수다.
   */
  private Map<String, Object> detail(Stored before, ValidatedAttemptLimit next) {
    Map<String, Object> detail = new LinkedHashMap<>();
    detail.put(
        NicknameAiAttemptLimitStore.FIELD_MAX_REJECTIONS,
        change(before.maxRejections(), next.maxRejections(), defaultValue.maxRejections()));
    detail.put(
        NicknameAiAttemptLimitStore.FIELD_WINDOW_MINUTES,
        change(before.windowMinutes(), next.windowMinutes(), defaultValue.windowMinutes()));
    return detail;
  }

  private static Map<String, Object> change(Integer from, int to, int defaultValue) {
    Map<String, Object> change = new LinkedHashMap<>();
    change.put("from", from == null ? defaultValue : from);
    change.put("to", to);
    change.put("fromDefault", from == null);
    return change;
  }

  private static void requireRange(String property, int value, int min, int max) {
    if (value < min || value > max) {
      throw new IllegalArgumentException(
          "%s는 %d~%d여야 합니다: %d".formatted(property, min, max, value));
    }
  }
}
