package com.yris.core.testsupport;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import org.slf4j.LoggerFactory;

/**
 * 한 클래스의 로거가 남긴 로그 이벤트를 모은다 — 로그 내용(개인정보를 싣지 않는지 등)을 단언하는 테스트용이다.
 *
 * <p>콘솔 출력을 가로채지 않고 로거에 직접 붙는다. 스프링 로깅 설정이 없는 단위 테스트는 로거 기본 레벨이 DEBUG라 다른 클래스(코덱 등)가 응답 본문을 콘솔에
 * 찍는데, 콘솔을 보면 그 출력까지 섞여 단언이 엉뚱하게 깨진다.
 *
 * <p>try-with-resources로 쓴다 — 닫지 않으면 붙인 수집기가 다음 테스트까지 남는다.
 */
public final class CapturedLogs implements AutoCloseable {

  private final Logger logger;
  private final ListAppender<ILoggingEvent> appender = new ListAppender<>();

  private CapturedLogs(Class<?> type) {
    this.logger = (Logger) LoggerFactory.getLogger(type);
    // 비동기 작업의 로그를 읽는 테스트가 있다 — 기본 ArrayList 면 쓰는 스레드와 읽는 스레드가 겹칠 때 깨진다.
    appender.list = new CopyOnWriteArrayList<>();
    appender.start();
    logger.addAppender(appender);
  }

  public static CapturedLogs of(Class<?> type) {
    return new CapturedLogs(type);
  }

  /** INFO 이벤트의 메시지(인자 치환 후) — 발생 순서대로. */
  public List<String> infos() {
    return messagesAt(Level.INFO);
  }

  /**
   * INFO 이벤트의 키-값 필드 — 발생 순서대로, 이벤트마다 메시지는 {@code message} 키로 함께 싣는다. 키-값 필드로 남기는 로그(구조화 로그의 맨 위
   * JSON 칸)를 단언하는 테스트용이다.
   */
  public List<Map<String, Object>> infoFields() {
    return appender.list.stream()
        .filter(event -> event.getLevel() == Level.INFO)
        .map(
            event -> {
              Map<String, Object> fields = new LinkedHashMap<>();
              fields.put("message", event.getFormattedMessage());
              if (event.getKeyValuePairs() != null) {
                event.getKeyValuePairs().forEach(pair -> fields.put(pair.key, pair.value));
              }
              return fields;
            })
        .toList();
  }

  /** WARN 이벤트의 메시지(인자 치환 후) — 발생 순서대로. */
  public List<String> warnings() {
    return messagesAt(Level.WARN);
  }

  /** ERROR 이벤트의 메시지 — 발생 순서대로. */
  public List<String> errors() {
    return messagesAt(Level.ERROR);
  }

  private List<String> messagesAt(Level level) {
    return appender.list.stream()
        .filter(event -> event.getLevel() == level)
        .map(ILoggingEvent::getFormattedMessage)
        .toList();
  }

  @Override
  public void close() {
    logger.detachAppender(appender);
    appender.stop();
  }
}
