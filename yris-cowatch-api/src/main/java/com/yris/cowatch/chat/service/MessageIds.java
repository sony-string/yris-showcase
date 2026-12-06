package com.yris.cowatch.chat.service;

import java.security.SecureRandom;
import java.time.Instant;
import java.util.HexFormat;
import org.springframework.stereotype.Component;

/**
 * 채팅 messageId를 발급하고 그 안의 서버 수신 시각을 꺼낸다.
 *
 * <p>형식은 {@code m_} + UUID v7 소문자 16진수 32자다. 앞 48비트가 밀리초 시각이라 고정 길이 사전순이 곧 발급 시각순이고, 시각을 따로 저장하지
 * 않는다. 같은 밀리초 안의 단조 증가는 보장하지 않는다 — 같은 밀리초에 온 메시지의 순서는 어느 쪽이어도 된다는 것이 제품 결정이다.
 *
 * <p>빈으로 두는 이유는 통합 테스트가 발급기를 고정값으로 바꿔 messageId 충돌을 재현하기 위해서다.
 */
@Component
public class MessageIds {

  static final String PREFIX = "m_";

  private static final HexFormat HEX = HexFormat.of();

  private final SecureRandom random = new SecureRandom();

  public String next() {
    byte[] bytes = new byte[16];
    random.nextBytes(bytes);
    long millis = System.currentTimeMillis();
    for (int i = 0; i < 6; i++) {
      bytes[i] = (byte) (millis >>> (40 - 8 * i));
    }
    bytes[6] = (byte) ((bytes[6] & 0x0F) | 0x70);
    bytes[8] = (byte) ((bytes[8] & 0x3F) | 0x80);
    return PREFIX + HEX.formatHex(bytes);
  }

  /**
   * messageId의 발급 시각(밀리초 정밀도)을 꺼낸다.
   *
   * @param messageId {@link #next()}가 발급한 값
   */
  public static Instant issuedAt(String messageId) {
    long millis = Long.parseLong(messageId, PREFIX.length(), PREFIX.length() + 12, 16);
    return Instant.ofEpochMilli(millis);
  }
}
