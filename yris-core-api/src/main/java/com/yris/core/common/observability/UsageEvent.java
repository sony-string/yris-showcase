package com.yris.core.common.observability;

import com.yris.core.common.observability.UsageEventType.FieldFormat;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import lombok.extern.slf4j.Slf4j;

/**
 * 이용 사건 한 건 — {@code UsageEvent.of(GUIDE_VIEW).with("anime_id", 3)…}로 만들어 {@link
 * UsageEvents#record}에 넘긴다.
 *
 * <p>그 종류가 선언한 칸만 받는다. 선언 밖 칸이나 형식이 다른 값은 버리고 경고만 남긴다 — 사건 하나 때문에 요청이 깨지면 안 되고, 잘못 실린 칸이 13개월 보관
 * 원본에 들어가서도 안 된다. 경고에는 값을 싣지 않는다(버린 값이 바로 실으면 안 되는 값일 수 있다).
 */
@Slf4j
public final class UsageEvent {

  private final UsageEventType type;
  private final Map<String, Object> fields = new LinkedHashMap<>();
  private Boolean loggedIn;

  private UsageEvent(UsageEventType type) {
    this.type = type;
    type.fields().keySet().forEach(name -> fields.put(name, null));
  }

  public static UsageEvent of(UsageEventType type) {
    return new UsageEvent(type);
  }

  /**
   * 사건별 칸 하나를 싣는다.
   *
   * @param value 숫자 칸은 {@link Integer}·{@link Long}, 문자 칸은 {@link String}·{@link Enum}(소문자 이름으로
   *     바꾼다). {@code null}은 어느 칸이든 받는다
   */
  public UsageEvent with(String name, Object value) {
    FieldFormat format = name == null ? null : type.fields().get(name);
    if (format == null) {
      log.warn("이용 사건에 선언되지 않은 칸을 버린다 — type={}, field={}", type, name);
      return this;
    }
    if (value == null) {
      fields.put(name, null);
      return this;
    }
    Object accepted = accept(format, value);
    if (accepted == null) {
      log.warn(
          "이용 사건 칸의 형식이 달라 값을 버린다 — type={}, field={}, expected={}, actual={}",
          type,
          name,
          format,
          value.getClass().getSimpleName());
    }
    fields.put(name, accepted);
    return this;
  }

  /** 그 요청이 로그인으로 처리됐는가를 직접 정한다. 부르지 않으면 기록기가 인증 결과로 정한다. */
  public UsageEvent loggedIn(boolean loggedIn) {
    this.loggedIn = loggedIn;
    return this;
  }

  UsageEventType type() {
    return type;
  }

  /** 선언한 칸 전부 — 값을 넣지 않은 칸은 {@code null}이다. */
  Map<String, Object> fields() {
    return Collections.unmodifiableMap(fields);
  }

  /** 직접 정했으면 그 값, 아니면 {@code null}. */
  Boolean loggedIn() {
    return loggedIn;
  }

  private static Object accept(FieldFormat format, Object value) {
    return switch (format) {
      case NUMBER -> value instanceof Integer || value instanceof Long ? value : null;
      case STRING -> {
        if (value instanceof String text) {
          yield text;
        }
        if (value instanceof Enum<?> constant) {
          yield constant.name().toLowerCase(Locale.ROOT);
        }
        yield null;
      }
    };
  }
}
