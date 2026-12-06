package com.yris.admin.nicknameai.service;

import com.yris.admin.nicknameai.exception.NicknameAiException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

/**
 * 닉네임 거절 시도 한도의 Redis 읽기·쓰기 — core-api 가 읽고 어드민이 쓰는 해시 하나({@value #KEY}). 기준값 해시({@link
 * NicknameAiThresholdStore})와 따로 둔다 — 한쪽 저장이 다른 해시를 건드리지 않는다(ARCH-FDH-327 LD-5).
 *
 * <p><strong>키·칸 이름·값 꼴이 core-api 와의 계약이다.</strong> 칸은 {@code maxRejections}·{@code
 * windowMinutes}(십진 정수 문자열)와 {@code updatedAt}(ISO-8601 UTC 시각)·{@code updatedBy}(어드민 계정 ID)다. core
 * 쪽 이름은 {@code NicknameAttemptLimitSettings}에 있고 대조 테스트가 두 이름을 견준다. 연결은 세션 저장소와 같은 것이라 타임아웃 500ms 가
 * 여기에도 걸린다.
 *
 * <p>Redis 실패({@link DataAccessException})는 여기서 {@code upstream-unavailable}로 접는다 — {@code detail}
 * 머리가 {@code attempt limit store}라 기준값 해시 실패·DB 실패와 갈린다.
 */
@Service
public class NicknameAiAttemptLimitStore {

  /** core-api 가 읽는 키 — 바꾸면 두 서비스가 서로 다른 곳을 본다. */
  public static final String KEY = "config:nickname-ai:attempt-limit";

  public static final String FIELD_MAX_REJECTIONS = "maxRejections";
  public static final String FIELD_WINDOW_MINUTES = "windowMinutes";
  public static final String FIELD_UPDATED_AT = "updatedAt";
  public static final String FIELD_UPDATED_BY = "updatedBy";

  static final int MIN_MAX_REJECTIONS = 1;
  static final int MAX_MAX_REJECTIONS = 100;
  static final int MIN_WINDOW_MINUTES = 1;
  static final int MAX_WINDOW_MINUTES = 1440;

  private static final List<String> FIELDS =
      List.of(FIELD_MAX_REJECTIONS, FIELD_WINDOW_MINUTES, FIELD_UPDATED_AT, FIELD_UPDATED_BY);

  /**
   * ASCII 숫자만 — 부호·공백·소수점·전각 숫자는 깨짐이다({@link Character#isDigit}은 전각 숫자도 받으므로 쓰지 않는다). 자릿수 상한은
   * {@code int} 넘침을 막는다. core-api 의 읽기와 같은 규칙이다.
   */
  private static final Pattern ASCII_DIGITS = Pattern.compile("[0-9]{1,9}");

  private static final Logger LOG = LoggerFactory.getLogger(NicknameAiAttemptLimitStore.class);

  private final StringRedisTemplate redis;

  public NicknameAiAttemptLimitStore(StringRedisTemplate redis) {
    this.redis = redis;
  }

  /**
   * 네 칸을 {@code HMGET} 한 번으로 읽는다. 없거나 계약 꼴이 아닌 칸은 null 이다 — 두 한도 칸은 범위 밖도 null 이다.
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
        maxRejections(values.get(0)),
        windowMinutes(values.get(1)),
        NicknameAiThresholdStore.instant(values.get(2)),
        values.get(3));
  }

  /**
   * 네 칸을 <strong>{@code HSET} 한 번</strong>으로 쓴다 — 읽는 쪽이 두 값 중 하나만 바뀐 상태를 보는 일이 없다. 명령 이름으로 직접 보내는
   * 이유는 {@link NicknameAiThresholdStore#write}와 같다.
   *
   * @throws NicknameAiException Redis 에 닿지 못하거나 응답이 늦으면 {@code upstream-unavailable}. 늦은 응답은 반영됐을
   *     수도 있다 — 화면이 다시 읽으면 실제 상태가 보인다
   */
  public void write(int maxRejections, int windowMinutes, Instant updatedAt, String updatedBy) {
    byte[][] arguments = {
      bytes(KEY),
      bytes(FIELD_MAX_REJECTIONS),
      bytes(Integer.toString(maxRejections)),
      bytes(FIELD_WINDOW_MINUTES),
      bytes(Integer.toString(windowMinutes)),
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

  /** 저장된 거절 횟수 한도 — ASCII 숫자만이고 1~100 이면 그 값, 아니면 null. */
  static Integer maxRejections(String raw) {
    return integer(raw, MIN_MAX_REJECTIONS, MAX_MAX_REJECTIONS);
  }

  /** 저장된 시간 창(분) — ASCII 숫자만이고 1~1440 이면 그 값, 아니면 null. */
  static Integer windowMinutes(String raw) {
    return integer(raw, MIN_WINDOW_MINUTES, MAX_WINDOW_MINUTES);
  }

  /** 칸 값을 정수로 — 앞뒤 공백도 다듬지 않는다. 어드민이 쓴 값이 아니면 «설정되지 않음»으로 보이는 편이 «적용 중»으로 잘못 보이는 것보다 낫다. */
  private static Integer integer(String raw, int min, int max) {
    if (raw == null || !ASCII_DIGITS.matcher(raw).matches()) {
      return null;
    }
    int value = Integer.parseInt(raw);
    return value >= min && value <= max ? value : null;
  }

  private static byte[] bytes(String value) {
    return value.getBytes(StandardCharsets.UTF_8);
  }

  private static NicknameAiException unavailable(String operation, DataAccessException exception) {
    // 원 메시지는 남기지 않는다 — 접속 주소가 섞인다. 클래스 이름으로 연결 실패와 시간 초과가 갈린다.
    LOG.warn(
        "닉네임 거절 시도 한도 Redis {} 실패 → 503. exception={}", operation, exception.getClass().getName());
    return NicknameAiException.attemptLimitStoreUnavailable(exception.getClass().getSimpleName());
  }

  /**
   * Redis 에 있는 그대로 — 칸마다 없거나 계약 꼴이 아니면 null.
   *
   * @param updatedBy 마지막으로 저장한 어드민 계정 ID
   */
  public record Stored(
      Integer maxRejections, Integer windowMinutes, Instant updatedAt, String updatedBy) {}
}
