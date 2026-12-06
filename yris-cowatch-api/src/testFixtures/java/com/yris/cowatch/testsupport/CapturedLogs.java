package com.yris.cowatch.testsupport;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.classic.spi.ThrowableProxyUtil;
import ch.qos.logback.core.read.ListAppender;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import org.slf4j.LoggerFactory;
import org.slf4j.event.KeyValuePair;

/**
 * 한 클래스(또는 이름·루트) 로거가 남긴 로그 이벤트를 모은다 — 로그 내용(방제·토큰을 싣지 않는지 등)을 단언하는 테스트용이다.
 *
 * <p>콘솔을 가로채지 않고 로거에 직접 붙는다. 콘솔을 보면 다른 클래스의 출력까지 섞여 단언이 엉뚱하게 깨진다. try-with-resources로 쓴다 — 닫지 않으면
 * 붙인 수집기가 다음 테스트까지 남는다.
 */
public final class CapturedLogs implements AutoCloseable {

  /**
   * 이벤트 하나.
   *
   * @param level 레벨 이름(INFO·WARN·ERROR)
   * @param message 인자를 치환한 메시지
   * @param keyValues SLF4J 키-값 — 구조화 로그에서 최상위 필드로 실리는 것들
   * @param threadName 남긴 스레드 이름
   * @param loggerName 로거 이름
   */
  public record Event(
      String level,
      String message,
      Map<String, Object> keyValues,
      String threadName,
      String loggerName) {}

  private final Logger logger;
  private final ListAppender<ILoggingEvent> appender = new ListAppender<>();

  private CapturedLogs(Logger logger) {
    this.logger = logger;
    // 비동기 작업의 로그를 읽는 테스트가 있다 — 쓰는 스레드와 읽는 스레드가 겹쳐도 깨지지 않게 한다.
    appender.list = new CopyOnWriteArrayList<>();
    appender.start();
    logger.addAppender(appender);
  }

  public static CapturedLogs of(Class<?> type) {
    return new CapturedLogs((Logger) LoggerFactory.getLogger(type));
  }

  /** 이름 로거에 붙는다 — 클래스가 아니라 이름으로 만든 로거(이용 사건의 {@code yris.event} 등)용이다. */
  public static CapturedLogs named(String loggerName) {
    return new CapturedLogs((Logger) LoggerFactory.getLogger(loggerName));
  }

  /** 루트 로거에 붙는다 — 앱 전체가 남긴 로그에 어떤 값이 실리지 않는지 단언할 때 쓴다. */
  public static CapturedLogs root() {
    return new CapturedLogs((Logger) LoggerFactory.getLogger(Logger.ROOT_LOGGER_NAME));
  }

  /** 모은 이벤트 전부 — 발생 순서대로. */
  public List<Event> events() {
    return appender.list.stream().map(CapturedLogs::toEvent).toList();
  }

  /** INFO 메시지 — 발생 순서대로. */
  public List<String> infos() {
    return messagesAt(Level.INFO);
  }

  /** WARN 메시지 — 발생 순서대로. */
  public List<String> warnings() {
    return messagesAt(Level.WARN);
  }

  /** ERROR 메시지 — 발생 순서대로. */
  public List<String> errors() {
    return messagesAt(Level.ERROR);
  }

  /** 이벤트마다 메시지·키-값·예외 스택을 이어 붙인 전문 — 발생 순서대로. */
  public List<String> fullTexts() {
    return appender.list.stream()
        .map(
            event ->
                toEvent(event)
                    + (event.getThrowableProxy() == null
                        ? ""
                        : ThrowableProxyUtil.asString(event.getThrowableProxy())))
        .toList();
  }

  /** 그 로거를 뺀 전문 — 이용 사건 줄({@code yris.event})처럼 따로 보는 로거를 빼고 운영 로그만 단언할 때 쓴다. */
  public List<String> fullTextsExcluding(String loggerName) {
    return appender.list.stream()
        .filter(event -> !loggerName.equals(event.getLoggerName()))
        .map(
            event ->
                toEvent(event)
                    + (event.getThrowableProxy() == null
                        ? ""
                        : ThrowableProxyUtil.asString(event.getThrowableProxy())))
        .toList();
  }

  private List<String> messagesAt(Level level) {
    return appender.list.stream()
        .filter(event -> event.getLevel() == level)
        .map(ILoggingEvent::getFormattedMessage)
        .toList();
  }

  private static Event toEvent(ILoggingEvent event) {
    Map<String, Object> keyValues = new LinkedHashMap<>();
    List<KeyValuePair> pairs = event.getKeyValuePairs();
    if (pairs != null) {
      pairs.forEach(pair -> keyValues.put(pair.key, pair.value));
    }
    return new Event(
        event.getLevel().toString(),
        event.getFormattedMessage(),
        keyValues,
        event.getThreadName(),
        event.getLoggerName());
  }

  @Override
  public void close() {
    logger.detachAppender(appender);
    appender.stop();
  }
}
