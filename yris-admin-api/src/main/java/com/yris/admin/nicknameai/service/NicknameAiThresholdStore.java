package com.yris.admin.nicknameai.service;

import com.yris.admin.nicknameai.exception.NicknameAiException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

/**
 * 닉네임 AI 기준값의 Redis 읽기·쓰기 — core-api 가 읽고 어드민이 쓰는 해시 하나({@value #KEY}).
 *
 * <p><strong>키·칸 이름·값 꼴이 core-api 와의 계약이다.</strong> 칸은 셋의 기준값({@code inappropriate}·{@code
 * political}·{@code impersonation} — 지수 없는 십진 문자열)과 {@code updatedAt}(ISO-8601 UTC 시각)·{@code
 * updatedBy}(어드민 계정 ID)다. 노드는 세션 저장소와 같은 공유 노드이고 연결도 같은 것을 쓴다 — 타임아웃 500ms 가 여기에도 걸린다.
 *
 * <p>전용 어댑터 레이어를 두지 않는다 — Boot 가 만든 {@link StringRedisTemplate}을 service 가 직접 부른다({@code
 * DynamoDbConfig}와 같은 판단). Redis 실패({@link DataAccessException})는 여기서 {@code upstream-unavailable}로
 * 접는다 — 같은 슬러그의 DB 실패와 {@code detail}로 갈린다.
 */
@Service
public class NicknameAiThresholdStore {

  /** core-api 가 읽는 키 — 바꾸면 두 서비스가 서로 다른 곳을 본다. */
  public static final String KEY = "config:nickname-ai:thresholds";

  public static final String FIELD_INAPPROPRIATE = "inappropriate";
  public static final String FIELD_POLITICAL = "political";
  public static final String FIELD_IMPERSONATION = "impersonation";
  public static final String FIELD_UPDATED_AT = "updatedAt";
  public static final String FIELD_UPDATED_BY = "updatedBy";

  private static final List<String> FIELDS =
      List.of(
          FIELD_INAPPROPRIATE,
          FIELD_POLITICAL,
          FIELD_IMPERSONATION,
          FIELD_UPDATED_AT,
          FIELD_UPDATED_BY);

  private static final Logger LOG = LoggerFactory.getLogger(NicknameAiThresholdStore.class);

  private final StringRedisTemplate redis;

  public NicknameAiThresholdStore(StringRedisTemplate redis) {
    this.redis = redis;
  }

  /**
   * 다섯 칸을 {@code HMGET} 한 번으로 읽는다. 없거나 계약 꼴이 아닌 칸은 null 이다 — 기준값은 0~1 밖이거나 소수 셋째 자리 이상이어도 null 이다.
   *
   * @throws NicknameAiException Redis 에 닿지 못하면 {@code upstream-unavailable}
   */
  public Stored read() {
    List<String> values;
    try {
      values = redis.<String, String>opsForHash().multiGet(KEY, FIELDS);
    } catch (DataAccessException exception) {
      throw unavailable("read", exception);
    }
    return new Stored(
        threshold(values.get(0)),
        threshold(values.get(1)),
        threshold(values.get(2)),
        instant(values.get(3)),
        values.get(4));
  }

  /**
   * 다섯 칸을 <strong>{@code HSET} 한 번</strong>으로 쓴다 — 읽는 쪽이 세 값 중 일부만 바뀐 상태를 보는 일이 없다.
   *
   * <p>{@code HMSET}(Spring 의 {@code putAll})을 쓰지 않는다. Redis 4.0 부터 여러 칸을 받는 {@code HSET}의 옛 이름이라
   * 폐기 예고된 명령이고, 계약도 {@code HSET}으로 적혀 있다. 그래서 명령 이름으로 직접 보낸다.
   *
   * @param thresholds 검사를 마친 세 값 — 끝자리 0 을 지운 꼴
   * @throws NicknameAiException Redis 에 닿지 못하거나 응답이 늦으면 {@code upstream-unavailable}. 늦은 응답은 반영됐을
   *     수도 있다 — 화면이 다시 읽으면 실제 상태가 보인다
   */
  public void write(
      BigDecimal inappropriate,
      BigDecimal political,
      BigDecimal impersonation,
      Instant updatedAt,
      String updatedBy) {
    byte[][] arguments = {
      bytes(KEY),
      bytes(FIELD_INAPPROPRIATE),
      bytes(format(inappropriate)),
      bytes(FIELD_POLITICAL),
      bytes(format(political)),
      bytes(FIELD_IMPERSONATION),
      bytes(format(impersonation)),
      bytes(FIELD_UPDATED_AT),
      bytes(updatedAt.toString()),
      bytes(FIELD_UPDATED_BY),
      bytes(updatedBy)
    };
    try {
      redis.execute((RedisCallback<Object>) connection -> connection.execute("HSET", arguments));
    } catch (DataAccessException exception) {
      throw unavailable("write", exception);
    }
  }

  /** 기준값의 저장 꼴 — 지수 없는 십진 문자열({@code 0.7}·{@code 0.65}·{@code 1}). */
  static String format(BigDecimal value) {
    return value.stripTrailingZeros().toPlainString();
  }

  /**
   * 저장된 기준값 — 십진수로 읽히고 0~1 안이며 끝자리 0 을 지운 뒤 소수 둘째 자리까지면 그 값(끝자리 0 을 지운 꼴), 아니면 null.
   *
   * <p>앞뒤 공백도 다듬지 않는다 — 어드민이 쓴 값이 아니면 «설정되지 않음»으로 보이는 편이 «적용 중»으로 잘못 보이는 것보다 낫다. 자릿수 규칙은 저장
   * 검증({@link NicknameAiThresholdRequestValidator#MAX_SCALE})과 같고 core-api 의 읽기({@code
   * NicknameAiThresholds})도 같은 규칙이다 — 한쪽만 받으면 화면이 «기본값»이라 말하는 칸을 판정은 손으로 넣은 값으로 쓴다.
   */
  static BigDecimal threshold(String raw) {
    if (raw == null) {
      return null;
    }
    BigDecimal value;
    try {
      value = new BigDecimal(raw);
    } catch (NumberFormatException exception) {
      return null;
    }
    if (!NicknameAiThresholdRequestValidator.acceptable(value)) {
      return null;
    }
    return value.stripTrailingZeros();
  }

  /** 저장된 시각 — ISO-8601 UTC 시각으로 읽히면 그 값, 아니면 null. */
  static Instant instant(String raw) {
    if (raw == null) {
      return null;
    }
    try {
      return Instant.parse(raw);
    } catch (DateTimeParseException exception) {
      return null;
    }
  }

  private static byte[] bytes(String value) {
    return value.getBytes(StandardCharsets.UTF_8);
  }

  private static NicknameAiException unavailable(String operation, DataAccessException exception) {
    // 원 메시지는 남기지 않는다 — 접속 주소가 섞인다. 클래스 이름으로 연결 실패와 시간 초과가 갈린다.
    LOG.warn(
        "닉네임 AI 기준값 Redis {} 실패 → 503. exception={}", operation, exception.getClass().getName());
    return NicknameAiException.storeUnavailable(exception.getClass().getSimpleName());
  }

  /**
   * Redis 에 있는 그대로 — 칸마다 없거나 계약 꼴이 아니면 null.
   *
   * @param updatedBy 마지막으로 저장한 어드민 계정 ID
   */
  public record Stored(
      BigDecimal inappropriate,
      BigDecimal political,
      BigDecimal impersonation,
      Instant updatedAt,
      String updatedBy) {}
}
