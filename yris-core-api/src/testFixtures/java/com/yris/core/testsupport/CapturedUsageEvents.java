package com.yris.core.testsupport;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.yris.core.common.observability.UsageEvents;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import org.slf4j.LoggerFactory;
import org.slf4j.event.KeyValuePair;

/**
 * 이용 사건 줄(로거 {@code yris.event})을 모은다 — 사건 칸을 키-값 그대로 단언하는 테스트용이다.
 *
 * <p>{@link #start()}가 기록을 켜고({@code UsageEvents.configure}) 닫을 때 끈다. 기록기 설정은 정적이라 문맥 캐시로 재사용된 기동
 * 값에 기대지 않고 테스트마다 직접 정한다. 웹 출처는 {@value #WEB_ORIGIN} 하나다.
 *
 * <p>try-with-resources나 {@code @AfterEach}에서 닫는다 — 닫지 않으면 수집기와 켜진 설정이 다음 테스트까지 남는다.
 */
public final class CapturedUsageEvents implements AutoCloseable {

  /** 웹으로 판정되는 출처 — 통합 테스트 문맥의 CORS 허용 목록과 같다. */
  public static final String WEB_ORIGIN = "http://localhost:5173";

  private final Logger logger;
  private final ListAppender<ILoggingEvent> appender = new ListAppender<>();

  private CapturedUsageEvents() {
    this.logger = (Logger) LoggerFactory.getLogger(UsageEvents.LOGGER_NAME);
    appender.list = new CopyOnWriteArrayList<>();
    appender.start();
    logger.addAppender(appender);
  }

  /** 기록을 켜고 모으기 시작한다. */
  public static CapturedUsageEvents start() {
    UsageEvents.configure(true, new String[] {WEB_ORIGIN});
    return new CapturedUsageEvents();
  }

  /** 기록을 끈 채로 모은다 — 「꺼짐이면 한 줄도 없다」를 보는 용도다. */
  public static CapturedUsageEvents startDisabled() {
    UsageEvents.configure(false, new String[] {WEB_ORIGIN});
    return new CapturedUsageEvents();
  }

  /** 모은 사건 전부 — 남은 순서대로. */
  public List<Event> all() {
    return appender.list.stream().map(CapturedUsageEvents::toEvent).toList();
  }

  /** {@code message}(예: {@code guide.view})가 같은 사건만. */
  public List<Event> of(String message) {
    return all().stream().filter(event -> event.message().equals(message)).toList();
  }

  /** 지금까지 모은 것을 비운다 — 준비 단계(가입·재발급)가 남긴 사건을 단언에서 떼어 낸다. */
  public void clear() {
    appender.list.clear();
  }

  @Override
  public void close() {
    logger.detachAppender(appender);
    appender.stop();
    UsageEvents.configure(false, new String[0]);
  }

  private static Event toEvent(ILoggingEvent event) {
    Map<String, Object> fields = new LinkedHashMap<>();
    List<KeyValuePair> pairs = event.getKeyValuePairs();
    if (pairs != null) {
      pairs.forEach(pair -> fields.put(pair.key, pair.value));
    }
    return new Event(
        event.getFormattedMessage(),
        Collections.unmodifiableMap(fields),
        event.getThreadName(),
        event.getLevel().toString());
  }

  /**
   * 사건 한 줄.
   *
   * @param fields 키-값 칸 — 남긴 순서대로이고, 값이 없는 칸은 {@code null}로 들어 있다
   */
  public record Event(String message, Map<String, Object> fields, String thread, String level) {

    public Object get(String name) {
      return fields.get(name);
    }
  }
}
