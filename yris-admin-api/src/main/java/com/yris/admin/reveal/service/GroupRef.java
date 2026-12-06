package com.yris.admin.reveal.service;

import com.yris.admin.reveal.exception.NameRevealException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.Base64;

/**
 * 묶음 참조 — 묶음 키를 경로에 싣는 모양(UTF-8 바이트의 base64url, 패딩 없음).
 *
 * <p>묶음 키를 경로에 그대로 싣지 않는 것은 키에 {@code /}·{@code %}·공백이 들 수 있기 때문이다 — 그대로 실으면 경로가 갈라지거나 인코딩이 두 번
 * 걸린다.
 *
 * <p>해독은 <strong>정규형만</strong> 받는다. 다시 인코딩해 같은 문자열이 나와야 한다 — 패딩을 붙였거나 남는 비트가 다른 참조는 같은 키를 가리켜도
 * 거절한다. 한 묶음에 참조가 하나여야 화면의 캐시 키와 서버의 판정이 갈리지 않는다.
 */
final class GroupRef {

  private static final Base64.Encoder ENCODER = Base64.getUrlEncoder().withoutPadding();
  private static final Base64.Decoder DECODER = Base64.getUrlDecoder();

  private GroupRef() {}

  /** 묶음 키 → 참조. */
  static String encode(String groupKey) {
    return ENCODER.encodeToString(groupKey.getBytes(StandardCharsets.UTF_8));
  }

  /**
   * 참조 → 묶음 키.
   *
   * @throws NameRevealException 비었거나, base64url이 아니거나, UTF-8이 아니거나, 정규형이 아니면 {@code invalid-query}
   */
  static String decode(String groupRef) {
    if (groupRef == null || groupRef.isBlank()) {
      throw NameRevealException.invalidQuery("groupRef must not be blank");
    }
    byte[] bytes;
    try {
      bytes = DECODER.decode(groupRef);
    } catch (IllegalArgumentException exception) {
      throw invalid(groupRef);
    }
    String groupKey;
    try {
      groupKey =
          StandardCharsets.UTF_8
              .newDecoder()
              .onMalformedInput(CodingErrorAction.REPORT)
              .onUnmappableCharacter(CodingErrorAction.REPORT)
              .decode(ByteBuffer.wrap(bytes))
              .toString();
    } catch (CharacterCodingException exception) {
      throw invalid(groupRef);
    }
    if (groupKey.isBlank() || !encode(groupKey).equals(groupRef)) {
      throw invalid(groupRef);
    }
    return groupKey;
  }

  private static NameRevealException invalid(String groupRef) {
    return NameRevealException.invalidQuery(
        "groupRef must be the unpadded base64url of a UTF-8 group key: " + groupRef);
  }
}
