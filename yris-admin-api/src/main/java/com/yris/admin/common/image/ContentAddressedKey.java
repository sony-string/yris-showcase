package com.yris.admin.common.image;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

/**
 * 키의 해시 세그먼트를 만든다 — {@code <키 몸통>.<sha256 앞16>.img}.
 *
 * <p>형식은 파이프라인이 정한 것을 그대로 따른다({@code FDH-9} SD-64). 두 벌로 갈리면 같은 버킷에 규칙이 다른 키가 섞이고, 그때부터 «이 객체는 누가
 * 만든 것인가»를 키만 보고 알 수 없다.
 *
 * <p><strong>확장자를 쓰지 않는 것도 그 규칙이다</strong>({@code .img} 고정). 브라우저가 보는 형식은 객체 메타데이터의 {@code
 * Content-Type}으로 간다 — 키에 형식을 박으면 같은 바이트가 형식 선언에 따라 다른 키를 갖는다.
 *
 * <p><strong>해시가 요건인 이유는 추측 불가다.</strong> 등록 직후 작품은 게시 상태가 닫혀 있는데, 키가 조립 가능하면 미공개 작품의 존재와 커버가
 * 샌다({@code infrastructure.md} 비서명 공개 URL 부속 조건 · {@code domain.md} §0 — 스포일러는 치명).
 */
public final class ContentAddressedKey {

  /** 앞 16자. 파이프라인이 쓰는 길이 그대로다 — 충돌 확률보다 두 벌로 갈리는 쪽이 훨씬 비싸다. */
  private static final int HASH_LENGTH = 16;

  private static final String EXTENSION = ".img";

  private ContentAddressedKey() {}

  /**
   * @param keyStem 확장자·해시 없는 키 몸통(예: {@code cover/7/cover})
   * @return 같은 바이트면 언제나 같은 값 — 재업로드가 같은 자리를 덮는 근거다
   */
  public static String of(String keyStem, byte[] bytes) {
    return keyStem + "." + sha256Prefix(bytes) + EXTENSION;
  }

  private static String sha256Prefix(byte[] bytes) {
    try {
      byte[] digest = MessageDigest.getInstance("SHA-256").digest(bytes);
      return HexFormat.of().formatHex(digest).substring(0, HASH_LENGTH);
    } catch (NoSuchAlgorithmException exception) {
      // SHA-256은 모든 JVM 구현이 제공해야 하는 알고리즘이라 이 자리에 도달하면 런타임이 깨진 것이다.
      throw new IllegalStateException("SHA-256을 쓸 수 없다", exception);
    }
  }
}
