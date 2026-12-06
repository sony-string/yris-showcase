package com.yris.core.users.service;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.IntPredicate;
import java.util.regex.Pattern;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

/**
 * 닉네임 거절 시도 한도의 설정 — 어드민이 고치는 Redis 해시 {@value #KEY}에서 두 칸({@value #MAX_REJECTIONS_FIELD}·{@value
 * #WINDOW_MINUTES_FIELD})을 읽는다. 쓰는 쪽은 admin-api다(ARCH-FDH-327 §4 · LD-5).
 *
 * <p><b>키·칸 이름의 자리는 여기 하나다.</b> admin-api의 대조 테스트가 이 파일의 상수를 읽어 어드민 서버의 이름과 견준다 — 같은 리터럴을 다른 파일에 두지
 * 않는다. 같은 해시의 {@code updatedAt}·{@code updatedBy}는 어드민 서버가 남기는 이력이라 읽지 않는다.
 *
 * <p><b>칸 해석</b>: ASCII 숫자만으로 된 정수(부호·공백·소수점·전각 숫자 없음)이고, {@value #MAX_REJECTIONS_FIELD}는 {@value
 * #MIN_MAX_REJECTIONS}~{@value #MAX_MAX_REJECTIONS}, {@value #WINDOW_MINUTES_FIELD}는 {@value
 * #MIN_WINDOW_MINUTES}~{@value #MAX_WINDOW_MINUTES}여야 한다. 그 밖은 깨짐이다.
 *
 * <p><b>칸마다 따로 물러선다</b>(기준값 읽기 {@link NicknameAiThresholds}와 같은 규칙): 칸이 없거나 깨졌거나 Redis를 읽지 못하면 그 칸은
 * 이 인스턴스의 마지막 값을, 그것도 없으면 설정 기본값({@link NicknameAttemptLimitProperties})을 쓴다. <b>판정은 이어
 * 간다</b> — 설정을 못 읽었다고 503을 내지 않는다(503은 회원별 횟수를 못 읽었을 때뿐이다, {@link NicknameAttemptLimit}).
 *
 * <p>연결은 기준값 읽기와 같은 200ms 전용 연결이다({@link NicknameAiRedisConnection}). 로그는 상태가 바뀔 때만 남긴다 — 읽기 실패로 바뀔
 * 때 WARN, 다시 읽힐 때 INFO, 칸 값이 잘못되면 그 칸·그 값마다 WARN, 바른 값이 처음 읽히거나 바뀌면 INFO다.
 */
@Slf4j
@Component
public class NicknameAttemptLimitSettings {

  /** 어드민 서버와 맞춘 해시 키 — 바꾸면 두 서버가 함께 바꿔야 한다. */
  public static final String KEY = "config:nickname-ai:attempt-limit";

  /** 시간 창 안에서 받는 거절 횟수 — 횟수가 이 값에 닿으면 429다. */
  public static final String MAX_REJECTIONS_FIELD = "maxRejections";

  /** 시간 창(분) — 첫 거절에 횟수 키의 TTL로 건다. */
  public static final String WINDOW_MINUTES_FIELD = "windowMinutes";

  /** 읽는 칸 — 이 순서가 읽는 순서다. */
  static final List<Object> FIELDS = List.of(MAX_REJECTIONS_FIELD, WINDOW_MINUTES_FIELD);

  static final int MIN_MAX_REJECTIONS = 1;
  static final int MAX_MAX_REJECTIONS = 100;
  static final int MIN_WINDOW_MINUTES = 1;
  static final int MAX_WINDOW_MINUTES = 1440;

  /** ASCII 숫자만 — {@link Character#isDigit}은 전각 숫자도 받으므로 쓰지 않는다. 자릿수 상한은 {@code int} 넘침을 막는다. */
  private static final Pattern ASCII_DIGITS = Pattern.compile("[0-9]{1,9}");

  private final NicknameAttemptLimitProperties defaults;
  private final StringRedisTemplate redisTemplate;

  /** 칸별 마지막 값 — 이 인스턴스(JVM)에만 있다. */
  private final Map<String, Integer> lastKnown = new ConcurrentHashMap<>();

  /** 칸별로 마지막에 경고한 잘못된 값 — 같은 값에 경고를 거듭하지 않는다. */
  private final Map<String, String> warnedInvalid = new ConcurrentHashMap<>();

  /** Redis를 읽지 못하는 상태인가 — 경고는 이 값이 바뀔 때만 남긴다. */
  private final AtomicBoolean readFailing = new AtomicBoolean();

  @Autowired
  public NicknameAttemptLimitSettings(
      NicknameAttemptLimitProperties defaults, NicknameAiRedisConnection redis) {
    this(defaults, redis.template());
  }

  /** 테스트가 Redis 계층을 갈아 끼우는 자리 — 연결을 만들지 않는다. */
  NicknameAttemptLimitSettings(
      NicknameAttemptLimitProperties defaults, StringRedisTemplate redisTemplate) {
    this.defaults = defaults;
    this.redisTemplate = redisTemplate;
  }

  /**
   * 지금의 한도 — Redis를 한 번 읽어({@code HMGET}) 칸마다 정한다. 예외를 던지지 않는다.
   *
   * <p>판정 3단계마다 한 번, 닉네임 문자 검사 400을 셀 때 한 번 부른다.
   */
  public Limit current() {
    List<Object> values = read();
    if (values == null) {
      return new Limit(
          fallback(MAX_REJECTIONS_FIELD, defaults.maxRejections()),
          fallback(WINDOW_MINUTES_FIELD, defaults.windowMinutes()));
    }
    return new Limit(
        resolve(
            MAX_REJECTIONS_FIELD,
            values.get(0),
            NicknameAttemptLimitSettings::validMaxRejections,
            defaults.maxRejections()),
        resolve(
            WINDOW_MINUTES_FIELD,
            values.get(1),
            NicknameAttemptLimitSettings::validWindowMinutes,
            defaults.windowMinutes()));
  }

  private List<Object> read() {
    List<Object> values;
    try {
      values = redisTemplate.opsForHash().multiGet(KEY, FIELDS);
    } catch (RuntimeException e) {
      readFailed(e);
      return null;
    }
    // 파이프라인·트랜잭션 밖의 HMGET은 칸 수만큼 돌려준다(없는 칸은 null). 어긋나면 읽기 실패로 다룬다.
    if (values == null || values.size() != FIELDS.size()) {
      readFailed(new IllegalStateException("HMGET 응답의 칸 수가 다르다: " + values));
      return null;
    }
    if (readFailing.compareAndSet(true, false)) {
      log.info("닉네임 거절 시도 한도 설정을 Redis에서 다시 읽었다 — key={}", KEY);
    }
    return values;
  }

  private void readFailed(RuntimeException e) {
    if (readFailing.compareAndSet(false, true)) {
      log.warn(
          "닉네임 거절 시도 한도 설정을 Redis에서 읽지 못했다 — 칸마다 마지막 값, 없으면 기본값({}번·{}분)으로 판정한다."
              + " 다시 읽힐 때까지 이 경고를 거듭하지 않는다. key={}",
          defaults.maxRejections(),
          defaults.windowMinutes(),
          KEY,
          e);
    }
  }

  private int resolve(String field, Object raw, IntPredicate valid, int defaultValue) {
    if (raw == null) {
      warnedInvalid.remove(field);
      return fallback(field, defaultValue);
    }
    String text = raw.toString();
    Integer value = parse(text, valid);
    if (value == null) {
      int fallback = fallback(field, defaultValue);
      if (!text.equals(warnedInvalid.put(field, text))) {
        log.warn(
            "닉네임 거절 시도 한도 칸이 잘못됐다 — key={}, field={}, value=\"{}\". 이 칸은 {}로 판정한다.",
            KEY,
            field,
            text,
            fallback);
      }
      return fallback;
    }
    warnedInvalid.remove(field);
    Integer previous = lastKnown.put(field, value);
    if (!Objects.equals(previous, value)) {
      log.info("닉네임 거절 시도 한도 — field={}, {} → {}", field, previous, value);
    }
    return value;
  }

  /** 칸 값을 쓸 수 없을 때 — 이 인스턴스의 마지막 값, 그것도 없으면 기본값. */
  private int fallback(String field, int defaultValue) {
    Integer known = lastKnown.get(field);
    return known == null ? defaultValue : known;
  }

  /**
   * 칸 값을 정수로 — ASCII 숫자만으로 된 정수이고 범위 안이어야 한다.
   *
   * @return 쓸 수 없는 값이면 {@code null}
   */
  static Integer parse(String text, IntPredicate valid) {
    if (!ASCII_DIGITS.matcher(text).matches()) {
      return null;
    }
    int value = Integer.parseInt(text);
    return valid.test(value) ? value : null;
  }

  static boolean validMaxRejections(int value) {
    return value >= MIN_MAX_REJECTIONS && value <= MAX_MAX_REJECTIONS;
  }

  static boolean validWindowMinutes(int value) {
    return value >= MIN_WINDOW_MINUTES && value <= MAX_WINDOW_MINUTES;
  }

  /**
   * 판정 한 번이 쓰는 한도.
   *
   * @param maxRejections 시간 창 안에서 받는 거절 횟수 — 횟수가 이 값 이상이면 429다
   * @param windowMinutes 시간 창(분) — 이 판정이 처음 만드는 횟수 키의 TTL이다
   */
  public record Limit(int maxRejections, int windowMinutes) {

    /** 시간 창. */
    public Duration window() {
      return Duration.ofMinutes(windowMinutes);
    }
  }
}
