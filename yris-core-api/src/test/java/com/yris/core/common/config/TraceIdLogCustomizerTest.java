package com.yris.core.common.config;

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

  private static final String LOGGER = "com.yris.core.auth.Probe";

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

  private static LoggingEvent event(String message, Map<String, String> mdc) {
    LoggingEvent event = new LoggingEvent();
    event.setLoggerName(LOGGER);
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
    JsonNode json = write(event("hi", Map.of("dd.trace_id", "1234567890")));

    assertThat(json.get("traceId").asString()).isEqualTo("1234567890");
    assertThat(json.get("dd.trace_id").asString()).isEqualTo("1234567890");
  }

  @Test
  @DisplayName("에이전트가 없어 추적 ID가 없으면 traceId 칸을 싣지 않는다")
  void omitsWithoutAgent() {
    JsonNode json = write(event("hi", Map.of()));

    assertThat(json.has("traceId")).isFalse();
  }

  @Test
  @DisplayName("메시지의 토큰과 민감 키 값을 가리고, 같은 이름의 칸을 두 번 싣지 않는다")
  void masksMessageAndPairs() {
    LoggingEvent event =
        event(
            "yris_rt=eyJx.y.z Authorization: Bearer eyJa.b.c",
            Map.of("Cookie", "yris_rt=abc; yris_vid=1"));
    event.setKeyValuePairs(List.of(new KeyValuePair("refreshToken", "opaque-value")));

    String line = writer.writeToString(event);
    JsonNode json = JsonMapper.builder().build().readTree(line);

    assertThat(json.get("message").asString())
        .isEqualTo("yris_rt=[token] Authorization: Bearer [token]");
    assertThat(json.get("Cookie").asString()).isEqualTo("[masked]");
    assertThat(json.get("refreshToken").asString()).isEqualTo("[masked]");
    assertThat(line.split("\"message\"", -1)).hasSize(2);
    assertThat(line).doesNotContain("yris-replaced:");
  }

  @Test
  @DisplayName("예외 스택의 토큰도 가린다")
  void masksStackTrace() {
    LoggingEvent event = event("failed", Map.of());
    event.setThrowableProxy(
        new ThrowableProxy(new IllegalStateException("rejected Bearer eyJa.b.c")));

    JsonNode json = write(event);

    assertThat(json.get("stack_trace").asString())
        .contains("rejected Bearer [token]")
        .doesNotContain("eyJa.b.c");
  }

  @Test
  @DisplayName("민감 값이 없는 메시지·키-값은 원문 그대로 싣는다")
  void keepsPlainValues() {
    LoggingEvent event = event("가이드 요청 저장 — animeId=3 at 12:00:03", Map.of());
    event.setKeyValuePairs(List.of(new KeyValuePair("lang", "ko")));

    JsonNode json = write(event);

    assertThat(json.get("message").asString()).isEqualTo("가이드 요청 저장 — animeId=3 at 12:00:03");
    assertThat(json.get("lang").asString()).isEqualTo("ko");
  }
}
