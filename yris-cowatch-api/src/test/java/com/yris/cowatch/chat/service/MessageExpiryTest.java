package com.yris.cowatch.chat.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import software.amazon.awssdk.services.dynamodb.model.AttributeValue;

/** 채팅 항목 만료 — 저장하는 항목마다 저장 시각 + 90일을 유닉스 초로 싣는다. */
class MessageExpiryTest {

  private static final Instant NOW = Instant.parse("2026-10-29T00:00:00Z");

  private final MessageExpiry expiry =
      new MessageExpiry(Clock.fixed(NOW, ZoneOffset.UTC), Duration.ofDays(90));

  @Test
  @DisplayName("expiresAt을 저장 시각 + 90일의 유닉스 초(숫자)로 더하고 다른 칸은 그대로 둔다")
  void addsExpiry() {
    Map<String, AttributeValue> item =
        Map.of("roomId", AttributeValue.fromS("r_1"), "messageId", AttributeValue.fromS("m_1"));

    assertThat(expiry.apply(item))
        .containsAllEntriesOf(item)
        .containsEntry(
            "expiresAt",
            AttributeValue.fromN(Long.toString(NOW.plus(Duration.ofDays(90)).getEpochSecond())))
        .hasSize(item.size() + 1);
  }
}
