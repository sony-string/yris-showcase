package com.yris.cowatch.common.realtime;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import tools.jackson.databind.JsonNode;

/** 운영 설정의 구조화 로그 한 줄에서 가림을 본다 — 콘솔 출력(JSON)을 붙잡아 읽는다. */
@ExtendWith(OutputCaptureExtension.class)
class LogMaskingIntegrationTest extends RealtimeTestSupport {

  private static final String SENSITIVE = "clientIp=203.0.113.7 Authorization: Bearer eyJa.b.c";

  @AfterEach
  void clearMdc() {
    MDC.clear();
  }

  /** 그 로거로 표시어를 붙인 WARN 한 줄을 남기고 그 JSON 줄을 돌려준다. */
  private static JsonNode logLine(CapturedOutput output, String logger, String message) {
    String marker = "probe-" + UUID.randomUUID();
    LoggerFactory.getLogger(logger)
        .atWarn()
        .addKeyValue("clientIp", "203.0.113.7")
        .addKeyValue("joinCode", "482913")
        .log(marker + " " + message);
    String line = output.getOut().lines().filter(l -> l.contains(marker)).findFirst().orElseThrow();
    return JSON.readTree(line);
  }

  @ParameterizedTest(name = "{0}")
  @CsvSource({
    "com.yris.cowatch.common.realtime.MaskProbe",
    "org.springframework.messaging.MaskProbe"
  })
  @DisplayName("A 로거·스프링 메시징 로거의 JSON 한 줄은 message·키-값의 IP·토큰·민감 키를 가리고 traceId는 그대로 싣는다")
  void masksOwnedLoggers(String logger, CapturedOutput output) {
    MDC.put("dd.trace_id", "1234567890");

    JsonNode line = logLine(output, logger, SENSITIVE);

    assertThat(line.get("message").asString())
        .endsWith("clientIp=[ip] Authorization: Bearer [token]");
    assertThat(line.get("clientIp").asString()).isEqualTo("[masked]");
    assertThat(line.get("joinCode").asString()).isEqualTo("[masked]");
    assertThat(line.get("traceId").asString()).isEqualTo("1234567890");
  }

  @Test
  @DisplayName("스프링 메시징 로거가 세션 속성을 통째로 찍은 글에서 x-client·사용자 에이전트 값을 가리고 이미 가린 IP는 그대로 둔다")
  void masksDumpedSessionAttributes(CapturedOutput output) {
    JsonNode line =
        logLine(
            output,
            "org.springframework.web.socket.messaging.StompSubProtocolHandler",
            "simpSessionAttributes={xClient=ext-1.2, clientIp=[ip], userAgent=Mozilla/5.0 X}");

    assertThat(line.get("message").asString())
        .endsWith("simpSessionAttributes={xClient=[masked], clientIp=[ip], userAgent=[masked]}");
  }

  @Test
  @DisplayName("다른 담당(동기화) 로거의 JSON 한 줄은 원문 그대로다")
  void keepsOtherLoggers(CapturedOutput output) {
    JsonNode line = logLine(output, "com.yris.cowatch.sync.MaskProbe", SENSITIVE);

    assertThat(line.get("message").asString()).endsWith(SENSITIVE);
    assertThat(line.get("clientIp").asString()).isEqualTo("203.0.113.7");
    assertThat(line.get("joinCode").asString()).isEqualTo("482913");
  }

  @ParameterizedTest(name = "{0}")
  @CsvSource(
      delimiter = '|',
      value = {"at 12:00:03 count 52 | at 12:00:03 count 52", "2001:db8::1 | [ip]"})
  @DisplayName("시각·숫자는 가리지 않고 줄인 IPv6는 가린다")
  void avoidsFalsePositives(String message, String expected, CapturedOutput output) {
    JsonNode line = logLine(output, "com.yris.cowatch.common.realtime.MaskProbe", message);

    assertThat(line.get("message").asString()).endsWith(" " + expected);
  }

  @Test
  @DisplayName(
      "RabbitMQ 연결 수신 스레드(「AMQP Connection 주소」)에서 남긴 bridge.disconnected 한 줄은"
          + " thread_name의 브로커 주소를 가리고, 다른 스레드 이름은 그대로다")
  void masksBrokerAddressInThreadName(CapturedOutput output) throws Exception {
    String marker = "probe-" + UUID.randomUUID();
    Runnable log =
        () ->
            LoggerFactory.getLogger("com.yris.cowatch.common.event.rabbit.BridgeConnectionState")
                .atWarn()
                .setMessage("bridge.disconnected")
                .addKeyValue("connection", "consume")
                .addKeyValue("probe", marker)
                .log();
    Thread amqp = Thread.ofPlatform().name("AMQP Connection 10.0.1.5:5671").start(log);
    amqp.join();
    Thread other = Thread.ofPlatform().name("bridge-maintenance").start(log);
    other.join();

    List<JsonNode> lines =
        output.getOut().lines().filter(l -> l.contains(marker)).map(JSON::readTree).toList();
    assertThat(lines)
        .extracting(line -> line.get("thread_name").asString())
        .containsExactly("AMQP Connection [masked]", "bridge-maintenance");
    assertThat(output.getOut()).doesNotContain("10.0.1.5");
  }
}
