package com.yris.cowatch.chat.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class MessageIdsTest {

  @Test
  @DisplayName("m_ + UUID v7 소문자 16진수 32자를 발급하고 앞 48비트에 발급 시각을 싣는다")
  void issuesUuidV7WithIssueTime() {
    long before = System.currentTimeMillis();
    String id = new MessageIds().next();
    long after = System.currentTimeMillis();

    assertThat(id).matches("^m_[0-9a-f]{32}$");
    assertThat(id.charAt(2 + 12)).isEqualTo('7');
    assertThat(id.charAt(2 + 16)).isIn('8', '9', 'a', 'b');
    assertThat(MessageIds.issuedAt(id))
        .isBetween(Instant.ofEpochMilli(before), Instant.ofEpochMilli(after));
  }
}
