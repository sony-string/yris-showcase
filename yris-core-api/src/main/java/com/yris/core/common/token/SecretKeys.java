package com.yris.core.common.token;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;

/**
 * 설정 문자열에서 256비트 대칭 키를 뽑는다.
 *
 * <p>SHA-256으로 유도하는 이유는 두 가지다: ① HS256(MACSigner)은 256비트 이상, JWE {@code A256GCM}은 <b>정확히</b> 256비트를
 * 요구해 시크릿 문자열 길이가 곧 부팅 실패로 이어진다. ② 길이 제약을 운영 시크릿 관리에 떠넘기지 않으면 "짧은 시크릿을 스페이스로 채우는" 식의 우회가 생긴다.
 *
 * <p>유도이지 늘리기가 아니다 — 시크릿의 엔트로피가 낮으면 결과 키의 엔트로피도 낮다. 시크릿 자체는 여전히 난수여야 한다.
 */
final class SecretKeys {

  /** 시크릿과 용도 표지 사이의 구분자 — 환경 변수로 주입하는 시크릿에는 들어갈 수 없는 문자라 이어 붙인 결과가 다른 시크릿 하나와 겹치지 않는다. */
  private static final char PURPOSE_SEPARATOR = '\u0000';

  private SecretKeys() {}

  static byte[] derive(String secret) {
    return sha256(requireSecret(secret));
  }

  /**
   * 한 시크릿에서 용도별로 갈린 키를 뽑는다 — 같은 시크릿의 {@link #derive(String)} 결과와도, 다른 용도의 결과와도 겹치지 않는다.
   *
   * <p>배포 주입값(시크릿)을 늘리지 않고 키만 가르고 싶을 때 쓴다. 시크릿을 교체하면 그 시크릿에서 유도한 키가 함께 바뀐다.
   */
  static byte[] derive(String secret, String purpose) {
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
