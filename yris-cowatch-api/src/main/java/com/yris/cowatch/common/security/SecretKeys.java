package com.yris.cowatch.common.security;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;

/**
 * 설정 문자열에서 256비트 대칭 키를 뽑는다 — core와 같은 규칙(시크릿의 SHA-256)이다.
 *
 * <p>규칙이 core와 한 글자라도 다르면 같은 시크릿을 받아도 core 토큰이 전부 서명 단계에서 떨어진다. 그래서 테스트가 core와 같은 시크릿으로 서명한 토큰을
 * 통과시키는지로 이 규칙을 고정한다.
 */
public final class SecretKeys {

  /** 시크릿과 용도 표지 사이의 구분자 — core와 같은 문자다. */
  private static final char PURPOSE_SEPARATOR = '\u0000';

  private SecretKeys() {}

  /**
   * 시크릿에서 HS256 키를 유도한다.
   *
   * @param secret 설정 문자열 — 비어 있으면 기동 실패로 드러낸다
   */
  public static byte[] derive(String secret) {
    return sha256(requireSecret(secret));
  }

  /**
   * 한 시크릿에서 용도별로 갈린 키를 유도한다 — 시크릿 뒤에 구분자와 용도 표지를 붙인 문자열의 SHA-256이다(core와 같은 규칙).
   *
   * @param secret 설정 문자열 — 비어 있으면 기동 실패로 드러낸다
   * @param purpose 용도 표지 — core가 같은 키를 만들 때 쓴 문자열과 같아야 한다
   */
  public static byte[] derive(String secret, String purpose) {
    return sha256(requireSecret(secret) + PURPOSE_SEPARATOR + purpose);
  }

  private static String requireSecret(String secret) {
    if (secret == null || secret.isBlank()) {
      throw new IllegalStateException("토큰 시크릿이 비어 있습니다 — yris.auth.token 설정을 확인하세요.");
    }
    return secret;
  }

  private static byte[] sha256(String value) {
    try {
      return MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException("SHA-256을 쓸 수 없는 JVM입니다.", e);
    }
  }
}
