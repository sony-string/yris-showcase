package com.yris.core.users.service;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

/**
 * 닉네임 AI 판정의 질문별 기준값 — 어드민이 고치는 Redis 해시 {@value #KEY}에서 읽는다. 쓰는 쪽은 admin-api다. 운영에서는 두 서버가 같은
 * ElastiCache 노드를 본다.
 *
 * <p>칸 셋({@value #INAPPROPRIATE_FIELD}·{@value #POLITICAL_FIELD}·{@value #IMPERSONATION_FIELD})이 질문
 * 셋의 기준값이고 값은 0~1 소수 문자열이다. 같은 해시의 {@code updatedAt}·{@code updatedBy}는 어드민 서버가 남기는 이력이라 읽지 않는다.
 *
 * <p><b>칸마다 따로 물러선다</b>: 값이 바르면 그 값을 쓰고, 이 인스턴스의 마지막 값으로 기억한다. 칸이 없거나, 숫자가 아니거나, 0~1 밖이거나, 끝자리 0을
 * 지운 뒤 소수 둘째 자리보다 잘거나, 앞뒤에 공백이 있거나, Redis를 읽지 못하면 그 칸은 마지막 값을 쓰고, 마지막 값도 없으면 설정값({@code
 * yris.users.nickname-ai.threshold})을 쓴다. 한 칸이 깨져도 다른 칸은 Redis 값을 그대로 쓴다. 칸이 지워져도 마지막 값을 계속 쓰므로,
 * 설정값으로 되돌리려면 칸을 지우지 말고 그 값을 적어야 한다.
 *
 * <p>소수 둘째 자리까지만 받는 것은 어드민 서버의 저장 검증과 같은 규칙이다(ARCH-FDH-327 §4). 앞뒤 공백을 깨짐으로 보는 것도 어드민 서버와 같다 — 한쪽만
 * 다듬으면 어드민 화면이 「깨짐」으로 보이는 칸을 판정은 쓰게 된다.
 *
 * <p><b>읽기 제한 시간</b>: 닉네임 판정 전용 연결({@link NicknameAiRedisConnection}, 200ms)로 읽는다. 거절 시도 한도도 같은 연결을
 * 쓴다.
 *
 * <p><b>로그는 상태가 바뀔 때만</b> 남긴다. Redis를 읽지 못하게 되면 WARN 한 줄, 다시 읽히면 INFO 한 줄이다. 칸 값이 잘못되면 그 칸·그 값마다
 * WARN 한 줄이다. 바른 값이 처음 읽히거나 바뀌면 INFO 한 줄이다. Redis가 죽은 동안 판정마다 같은 줄이 쌓이지 않게 하기 위해서다. 칸이 없는 것은 어드민이
 * 아직 정하지 않은 평상시라 남기지 않는다.
 */
@Slf4j
@Component
public class NicknameAiThresholds {

  /** 어드민 서버와 맞춘 해시 키 — 바꾸면 두 서버가 함께 바꿔야 한다. */
  public static final String KEY = "config:nickname-ai:thresholds";

  /** 해시 칸 이름 — 질문 이름에서 {@code _nickname}을 뗀 것이다. 응답·기록의 기준값 칸도 이 이름을 쓴다. */
  public static final String INAPPROPRIATE_FIELD = "inappropriate";

  public static final String POLITICAL_FIELD = "political";
  public static final String IMPERSONATION_FIELD = "impersonation";

  /** 읽는 칸 — 이 순서가 읽는 순서이자 응답·기록의 칸 순서다. */
  static final List<Object> FIELDS =
      List.of(INAPPROPRIATE_FIELD, POLITICAL_FIELD, IMPERSONATION_FIELD);

  /** 기준값 칸이 받는 소수 자릿수 — 끝자리 0을 지운 뒤 센다({@code 0.700}은 0.7이라 받는다). 어드민 서버의 저장 검증과 같다. */
  static final int THRESHOLD_DECIMALS = 2;

  private final double defaultThreshold;
  private final StringRedisTemplate redisTemplate;

  /** 칸별 마지막 값 — 이 인스턴스(JVM)에만 있다. */
  private final Map<String, Double> lastKnown = new ConcurrentHashMap<>();

  /** 칸별로 마지막에 경고한 잘못된 값 — 같은 값에 경고를 거듭하지 않는다. 바른 값이나 빈 칸을 읽으면 지운다. */
  private final Map<String, String> warnedInvalid = new ConcurrentHashMap<>();

  /** Redis를 읽지 못하는 상태인가 — 경고는 이 값이 바뀔 때만 남긴다. */
  private final AtomicBoolean readFailing = new AtomicBoolean();

  @Autowired
  public NicknameAiThresholds(NicknameAiProperties properties, NicknameAiRedisConnection redis) {
    this(properties.threshold(), redis.template());
  }

  /** 테스트가 Redis 계층을 갈아 끼우는 자리 — 연결을 만들지 않는다. */
  NicknameAiThresholds(double defaultThreshold, StringRedisTemplate redisTemplate) {
    this.defaultThreshold = defaultThreshold;
    this.redisTemplate = redisTemplate;
  }

  /**
   * 지금의 기준값 셋 — Redis를 한 번 읽어 칸마다 정한다. 판정 한 번에 한 번 부르고, 그 판정의 세 질문이 이 묶음 하나를 쓴다.
   *
   * <p>예외를 던지지 않는다. Redis를 못 읽어도 칸마다 마지막 값이나 설정값으로 채워 돌려준다.
   */
  public Snapshot snapshot() {
    List<Object> values = read();
    if (values == null) {
      return new Snapshot(
          fallback(INAPPROPRIATE_FIELD), fallback(POLITICAL_FIELD), fallback(IMPERSONATION_FIELD));
    }
    return new Snapshot(
        resolve(INAPPROPRIATE_FIELD, values.get(0)),
        resolve(POLITICAL_FIELD, values.get(1)),
        resolve(IMPERSONATION_FIELD, values.get(2)));
  }

  /** 칸 셋을 한 번에 읽는다({@code HMGET}). 키가 없으면 셋 다 {@code null}이다. 읽지 못했으면 {@code null}을 돌려준다. */
  private List<Object> read() {
    List<Object> values;
    try {
      values = redisTemplate.opsForHash().multiGet(KEY, FIELDS);
    } catch (RuntimeException e) {
      readFailed(e);
      return null;
    }
    // 파이프라인·트랜잭션 밖의 HMGET은 칸 수만큼 돌려준다(없는 칸은 null). 어긋나면 빈 칸으로 보지 않고 읽기 실패로 다룬다.
    if (values == null || values.size() != FIELDS.size()) {
      readFailed(new IllegalStateException("HMGET 응답의 칸 수가 다르다: " + values));
      return null;
    }
    if (readFailing.compareAndSet(true, false)) {
      log.info("닉네임 AI 기준값을 Redis에서 다시 읽었다 — key={}", KEY);
    }
    return values;
  }

  private void readFailed(RuntimeException e) {
    if (readFailing.compareAndSet(false, true)) {
      log.warn(
          "닉네임 AI 기준값을 Redis에서 읽지 못했다 — 칸마다 마지막 값, 없으면 설정값({})으로 판정한다. 다시 읽힐 때까지 이 경고를 거듭하지 않는다."
              + " key={}",
          defaultThreshold,
          KEY,
          e);
    }
  }

  private Threshold resolve(String field, Object raw) {
    if (raw == null) {
      warnedInvalid.remove(field);
      return fallback(field);
    }
    String text = raw.toString();
    Double value = parse(text);
    if (value == null) {
      Threshold fallback = fallback(field);
      if (!text.equals(warnedInvalid.put(field, text))) {
        log.warn(
            "닉네임 AI 기준값 칸이 잘못됐다 — key={}, field={}, value=\"{}\". 0~1, 소수 둘째 자리까지여야 한다. 이 칸은 {}({})로"
                + " 판정한다.",
            KEY,
            field,
            text,
            fallback.value(),
            fallback.source().label());
      }
      return fallback;
    }
    warnedInvalid.remove(field);
    Double previous = lastKnown.put(field, value);
    if (!Objects.equals(previous, value)) {
      log.info("닉네임 AI 기준값 — field={}, {} → {}", field, previous, value);
    }
    return new Threshold(value, Source.REDIS);
  }

  /** 칸 값을 쓸 수 없을 때 — 이 인스턴스의 마지막 값, 그것도 없으면 설정값. */
  private Threshold fallback(String field) {
    Double known = lastKnown.get(field);
    return known == null
        ? new Threshold(defaultThreshold, Source.DEFAULT)
        : new Threshold(known, Source.LAST_KNOWN);
  }

  /**
   * 칸 값을 기준값으로 — {@link BigDecimal}이 읽는 십진 문자열 중 0~1이고, 끝자리 0을 지운 뒤 소수 둘째 자리까지인 수만 받는다. 앞뒤 공백은 다듬지
   * 않는다 — {@link BigDecimal}이 읽지 못해 깨짐이 된다. {@code NaN}·무한대도 읽지 못한다.
   *
   * <p>설정값({@code yris.users.nickname-ai.threshold})의 기동 검사도 같은 규칙을 쓴다({@link #acceptable}).
   *
   * @return 쓸 수 없는 값이면 {@code null}
   */
  static Double parse(String text) {
    BigDecimal decimal;
    try {
      decimal = new BigDecimal(text);
    } catch (NumberFormatException e) {
      return null;
    }
    return acceptable(decimal) ? decimal.doubleValue() : null;
  }

  /** 0~1이고 끝자리 0을 지운 뒤 소수 둘째 자리까지인가. */
  static boolean acceptable(BigDecimal value) {
    return value.signum() >= 0
        && value.compareTo(BigDecimal.ONE) <= 0
        && value.stripTrailingZeros().scale() <= THRESHOLD_DECIMALS;
  }

  /** 기준값을 정한 곳 — 응답·기록에는 {@link #label()}로 싣는다. */
  public enum Source {
    /** Redis의 바른 값. */
    REDIS("redis"),
    /** 칸을 쓸 수 없어 이 인스턴스가 마지막으로 읽은 바른 값을 썼다. */
    LAST_KNOWN("last-known"),
    /** 칸을 쓸 수 없고 마지막 값도 없어 설정값을 썼다. */
    DEFAULT("default");

    private final String label;

    Source(String label) {
      this.label = label;
    }

    public String label() {
      return label;
    }
  }

  /**
   * 질문 하나의 기준값.
   *
   * @param value 차단 기준 확률 — 확률이 이 값 이상이면 차단이다
   * @param source 이 값을 정한 곳
   */
  public record Threshold(double value, Source source) {}

  /**
   * 판정 한 번이 쓰는 기준값 셋 — 질문마다 하나다.
   *
   * @param inappropriate {@value NicknameAiJudge#INAPPROPRIATE_QUESTION}의 기준값
   * @param political {@value NicknameAiJudge#POLITICAL_QUESTION}의 기준값
   * @param impersonation {@value NicknameAiJudge#IMPERSONATION_QUESTION}의 기준값
   */
  public record Snapshot(Threshold inappropriate, Threshold political, Threshold impersonation) {

    /** 셋 다 설정값인 묶음 — Redis에 아무것도 없고 마지막 값도 없을 때의 모양이다. 단위 테스트가 기본 묶음을 직접 만들 때 쓴다. */
    public static Snapshot ofDefault(double threshold) {
      Threshold value = new Threshold(threshold, Source.DEFAULT);
      return new Snapshot(value, value, value);
    }

    /**
     * 질문 이름으로 기준값을 꺼낸다.
     *
     * @throws IllegalArgumentException 묻지 않는 질문 이름일 때
     */
    public Threshold of(String question) {
      return switch (question) {
        case NicknameAiJudge.INAPPROPRIATE_QUESTION -> inappropriate;
        case NicknameAiJudge.POLITICAL_QUESTION -> political;
        case NicknameAiJudge.IMPERSONATION_QUESTION -> impersonation;
        default -> throw new IllegalArgumentException("기준값이 없는 질문이다: " + question);
      };
    }

    /** 칸 이름 → 기준값 — 해시 칸 순서. 응답·Langfuse 메타 {@code thresholds}의 모양이다. */
    public Map<String, Double> values() {
      Map<String, Double> values = new LinkedHashMap<>();
      values.put(INAPPROPRIATE_FIELD, inappropriate.value());
      values.put(POLITICAL_FIELD, political.value());
      values.put(IMPERSONATION_FIELD, impersonation.value());
      return values;
    }

    /**
     * 칸 이름 → 출처({@code redis}·{@code last-known}·{@code default}) — 응답·Langfuse 메타 {@code
     * thresholdSources}의 모양이다.
     */
    public Map<String, String> sources() {
      Map<String, String> sources = new LinkedHashMap<>();
      sources.put(INAPPROPRIATE_FIELD, inappropriate.source().label());
      sources.put(POLITICAL_FIELD, political.source().label());
      sources.put(IMPERSONATION_FIELD, impersonation.source().label());
      return sources;
    }
  }
}
