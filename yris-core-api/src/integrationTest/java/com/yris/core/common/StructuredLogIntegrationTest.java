package com.yris.core.common;

import static org.assertj.core.api.Assertions.assertThat;

import com.yris.core.support.AuthIntegrationTestSupport;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** 앱 설정 그대로의 콘솔 로그 한 줄 — 출력(JSON)을 붙잡아 필드 이름·추적 ID·가림을 본다. */
@ExtendWith(OutputCaptureExtension.class)
class StructuredLogIntegrationTest extends AuthIntegrationTestSupport {

  private static final ObjectMapper JSON = new ObjectMapper();
  private static final String LOGGER = "com.yris.core.common.LogProbe";

  @AfterEach
  void clearMdc() {
    MDC.clear();
  }

  /** 표시어를 붙인 WARN 한 줄을 남기고 그 JSON 줄을 돌려준다. */
  private static JsonNode logLine(CapturedOutput output, String message) {
    String marker = "probe-" + UUID.randomUUID();
    LoggerFactory.getLogger(LOGGER)
        .atWarn()
        .addKeyValue("refreshToken", "opaque-value")
        .log(marker + " " + message);
    String line = output.getOut().lines().filter(l -> l.contains(marker)).findFirst().orElseThrow();
    return JSON.readTree(line);
  }

  @Test
  @DisplayName(
      "한 줄 JSON에 timestamp·level·service·traceId·logger·message를 싣고 Datadog 추적 ID를 traceId로 옮긴다")
  void writesRequiredFields(CapturedOutput output) {
    MDC.put("dd.trace_id", "1234567890");

    JsonNode line = logLine(output, "hello");

    assertThat(Instant.parse(line.get("timestamp").asString())).isNotNull();
    assertThat(line.get("level").asString()).isEqualTo("WARN");
    assertThat(line.get("service").asString()).isEqualTo("yris-core-api");
    assertThat(line.get("traceId").asString()).isEqualTo("1234567890");
    assertThat(line.get("dd.trace_id").asString()).isEqualTo("1234567890");
    assertThat(line.get("logger").asString()).isEqualTo(LOGGER);
    assertThat(line.get("message").asString()).endsWith(" hello");
    assertThat(line.has("@timestamp")).isFalse();
    assertThat(line.has("logger_name")).isFalse();
  }

  @Test
  @DisplayName("에이전트가 없으면 traceId 칸이 없다")
  void omitsTraceIdWithoutAgent(CapturedOutput output) {
    JsonNode line = logLine(output, "hello");

    assertThat(line.has("traceId")).isFalse();
  }

  @Test
  @DisplayName("메시지의 토큰과 민감 키 값을 가린다")
  void masksSensitiveValues(CapturedOutput output) {
    JsonNode line = logLine(output, "yris_rt=eyJa.b.c Authorization: Bearer eyJa.b.c");

    assertThat(line.get("message").asString())
        .endsWith(" yris_rt=[token] Authorization: Bearer [token]");
    assertThat(line.get("refreshToken").asString()).isEqualTo("[masked]");
  }
}
