package com.yris.cowatch.common.config;

import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.classic.spi.IThrowableProxy;
import ch.qos.logback.classic.spi.ThrowableProxyUtil;
import java.util.Set;
import org.slf4j.event.KeyValuePair;
import org.springframework.boot.json.JsonWriter;
import org.springframework.boot.json.JsonWriter.MemberPath;
import org.springframework.boot.logging.structured.StructuredLoggingJsonMembersCustomizer;

/**
 * 구조화 로그(한 줄 JSON)에 {@code traceId}를 싣고 A 소유 로그의 민감 값을 가린다 — 설정 {@code
 * logging.structured.json.customizer}가 가리키는 유일한 사용자 지정 클래스다(같은 설정 키를 두 곳에서 따로 지정하면 나중 값만 남는다).
 *
 * <p>추적 ID는 Datadog 자바 에이전트가 로그 문맥(MDC)에 {@code dd.trace_id}로 넣는다. Datadog의 추적·로그 연결은 그 이름을 보므로 이름을
 * 바꾸지 않고 두고, 팀 로그 규약의 필드 이름({@code traceId})으로 같은 값을 한 번 더 싣는다. 에이전트가 없는 로컬·테스트에서는 값이 없어 칸도 없다.
 *
 * <p>가림: 기본 형식의 {@code message}·{@code stack_trace}·키-값(MDC 포함) 멤버를 경로로 걸러 내고, 로거가 A 소유면 가린 값을 아니면
 * 원값을 내는 추출기로 다시 더한다. {@code thread_name}도 걸러 내 다시 더한다 — RabbitMQ 연결 수신 스레드 이름의 브로커 주소는 로거와 상관없이
 * 가린다. 걸러 낸 이름과 겹치지 않게 표시 접두를 붙여 더하고 이름 처리기가 접두를 뗀다 — 경로 필터는 같은 이름의 새 멤버도 걸러 내기 때문이다.
 */
public class TraceIdLogCustomizer implements StructuredLoggingJsonMembersCustomizer<ILoggingEvent> {

  static final String DATADOG_TRACE_ID = "dd.trace_id";

  /** 다시 더한 멤버의 표시 접두 — 출력 전에 뗀다. */
  static final String REPLACED = "yris-replaced:";

  /** 그대로 두는 최상위 멤버 — 이 밖(메시지·스택·키-값)은 가린 값으로 다시 더한다. */
  private static final Set<String> KEPT =
      Set.of(
          "@timestamp",
          "@version",
          "logger_name",
          "level",
          "level_value",
          "tags",
          "service",
          "traceId");

  @Override
  public void customize(JsonWriter.Members<ILoggingEvent> members) {
    members.add("traceId", event -> event.getMDCPropertyMap().get(DATADOG_TRACE_ID)).whenNotNull();
    members.applyingPathFilter(TraceIdLogCustomizer::replaced);
    members.add(
        REPLACED + "message",
        event -> LogMasker.text(event.getLoggerName(), event.getFormattedMessage()));
    members.add(REPLACED + "stack_trace", TraceIdLogCustomizer::stackTrace).whenNotNull();
    members.add(REPLACED + "thread_name", event -> LogMasker.threadName(event.getThreadName()));
    members
        .add()
        .usingPairs(
            (event, pairs) -> {
              String logger = event.getLoggerName();
              event
                  .getMDCPropertyMap()
                  .forEach(
                      (key, value) ->
                          pairs.accept(REPLACED + key, LogMasker.pair(logger, key, value)));
              if (event.getKeyValuePairs() != null) {
                for (KeyValuePair pair : event.getKeyValuePairs()) {
                  pairs.accept(REPLACED + pair.key, LogMasker.pair(logger, pair.key, pair.value));
                }
              }
            });
    members.applyingNameProcessor(
        (path, name) -> name.startsWith(REPLACED) ? name.substring(REPLACED.length()) : name);
  }

  /** 걸러 낼 최상위 멤버 — 다시 더한 것과 그대로 두는 것은 남긴다. */
  static boolean replaced(MemberPath path) {
    MemberPath parent = path.parent();
    String name = path.name();
    if (parent == null || parent.parent() != null || name == null || name.isEmpty()) {
      return false;
    }
    return !name.startsWith(REPLACED) && !KEPT.contains(name);
  }

  private static String stackTrace(ILoggingEvent event) {
    IThrowableProxy proxy = event.getThrowableProxy();
    return proxy == null
        ? null
        : LogMasker.text(event.getLoggerName(), ThrowableProxyUtil.asString(proxy));
  }
}
