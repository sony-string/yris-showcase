package com.yris.cowatch.common.config;

import static org.assertj.core.api.Assertions.assertThat;

import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.classic.spi.LoggingEvent;
import ch.qos.logback.classic.spi.ThrowableProxy;
import ch.qos.logback.classic.spi.ThrowableProxyUtil;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.event.KeyValuePair;
import org.springframework.boot.json.JsonWriter;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** 구조화 로그 사용자 지정 — 기본 형식이 내는 멤버(메시지·스택·키-값)를 흉내 낸 뒤 이 클래스를 건다. */
class TraceIdLogCustomizerTest {

  private static final String OWNED = "com.yris.cowatch.common.realtime.Probe";
  private static final String OTHER = "com.yris.cowatch.sync.Probe";

  private final JsonWriter<ILoggingEvent> writer =
      JsonWriter.of(
          members -> {
            members.add("logger_name", ILoggingEvent::getLoggerName);
            members.add("message", ILoggingEvent::getFormattedMessage);
            members
                .add()
                .usingPairs(
                    (event, pairs) -> {
                      event.getMDCPropertyMap().forEach(pairs::accept);
                      if (event.getKeyValuePairs() != null) {
                        event
                            .getKeyValuePairs()
                            .forEach(pair -> pairs.accept(pair.key, pair.value));
                      }
                    });
            members
                .add(
                    "stack_trace",
                    event ->
                        event.getThrowableProxy() == null
                            ? null
                            : ThrowableProxyUtil.asString(event.getThrowableProxy()))
                .whenNotNull();
            new TraceIdLogCustomizer().customize(members);
          });

  private static LoggingEvent event(String logger, String message, Map<String, String> mdc) {
    LoggingEvent event = new LoggingEvent();
    event.setLoggerName(logger);
    event.setMessage(message);
    event.setMDCPropertyMap(mdc);
    return event;
  }

  private JsonNode write(LoggingEvent event) {
    return JsonMapper.builder().build().readTree(writer.writeToString(event));
  }

  @Test
  @DisplayName("Datadog 에이전트가 넣은 dd.trace_id를 traceId로 한 번 더 싣고 원래 칸도 그대로 둔다")
  void copiesDatadogTraceId() {
    JsonNode json = write(event(OTHER, "hi", Map.of("dd.trace_id", "1234567890")));

    assertThat(json.get("traceId").asString()).isEqualTo("1234567890");
    assertThat(json.get("dd.trace_id").asString()).isEqualTo("1234567890");
  }

  @Test
  @DisplayName("에이전트가 없어 추적 ID가 없으면 traceId 칸을 싣지 않는다")
  void omitsWithoutAgent() {
    JsonNode json = write(event(OTHER, "hi", Map.of()));

    assertThat(json.has("traceId")).isFalse();
  }

  @Test
  @DisplayName("A 소유 로거는 메시지의 IP·토큰과 민감 키 값을 가리고, 같은 이름의 칸을 두 번 싣지 않는다")
  void masksOwnedLogger() {
    LoggingEvent event =
        event(
            OWNED,
            "clientIp=203.0.113.7 Authorization: Bearer eyJa.b.c",
            Map.of("clientIp", "203.0.113.7"));
    event.setKeyValuePairs(List.of(new KeyValuePair("joinCode", "482913")));

    String line = writer.writeToString(event);
    JsonNode json = JsonMapper.builder().build().readTree(line);

    assertThat(json.get("message").asString())
        .isEqualTo("clientIp=[ip] Authorization: Bearer [token]");
    assertThat(json.get("clientIp").asString()).isEqualTo("[masked]");
    assertThat(json.get("joinCode").asString()).isEqualTo("[masked]");
    assertThat(line.split("\"message\"", -1)).hasSize(2);
    assertThat(line).doesNotContain("yris-replaced:");
  }

  @Test
  @DisplayName("A 소유 로거의 예외 스택도 IP를 가린다")
  void masksOwnedStackTrace() {
    LoggingEvent event = event(OWNED, "failed", Map.of());
    event.setThrowableProxy(new ThrowableProxy(new IllegalStateException("from 203.0.113.7")));

    JsonNode json = write(event);

    assertThat(json.get("stack_trace").asString())
        .contains("from [ip]")
        .doesNotContain("203.0.113.7");
  }

  @Test
  @DisplayName("A 소유가 아닌 로거는 메시지·키-값을 원문 그대로 싣는다")
  void keepsOtherLogger() {
    JsonNode json =
        write(
            event(
                OTHER,
                "clientIp=203.0.113.7 Authorization: Bearer eyJa.b.c",
                Map.of("clientIp", "203.0.113.7")));

    assertThat(json.get("message").asString())
        .isEqualTo("clientIp=203.0.113.7 Authorization: Bearer eyJa.b.c");
    assertThat(json.get("clientIp").asString()).isEqualTo("203.0.113.7");
  }
}
