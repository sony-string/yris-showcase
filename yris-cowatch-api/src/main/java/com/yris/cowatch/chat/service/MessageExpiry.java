package com.yris.cowatch.chat.service;

import java.time.Clock;
import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.services.dynamodb.model.AttributeValue;

/**
 * 채팅 항목의 만료 시각 — 저장하는 모든 항목(채팅·입장 알림)에 {@value #ATTRIBUTE}(유닉스 초, 저장 시각 + 보관 기간)를 싣는다.
 *
 * <p>채팅 표의 TTL이 이 칸으로 보관 기간이 지난 항목을 지운다(처리방침과 같은 90일). 읽는 쪽(최근 대화·신고)은 이 칸을 보지 않는다. 이 칸이 생기기 전에 쌓인
 * 항목은 따로 채운다({@link com.yris.cowatch.chat.tool.ChatMessageTtlBackfill}).
 */
@Component
public class MessageExpiry {

  /** 채팅 표의 TTL 속성 이름 — 인프라가 이 이름으로 TTL을 켠다. 바꾸면 인프라와 함께 바꾼다. */
  public static final String ATTRIBUTE = "expiresAt";

  private final Clock clock;
  private final Duration retention;

  public MessageExpiry(Clock clock, @Value("${yris.chat.message-retention}") Duration retention) {
    this.clock = clock;
    this.retention = retention;
  }

  /** 만료 칸을 더한 새 항목 — 받은 항목의 다른 칸은 그대로다. */
  public Map<String, AttributeValue> apply(Map<String, AttributeValue> item) {
    Map<String, AttributeValue> expiring = new HashMap<>(item);
    expiring.put(
        ATTRIBUTE,
        AttributeValue.fromN(Long.toString(clock.instant().plus(retention).getEpochSecond())));
    return Map.copyOf(expiring);
  }
}
