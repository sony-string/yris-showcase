package com.yris.admin.common.image;

import com.yris.admin.common.exception.CoverImageException;
import java.util.Arrays;

/**
 * 커버 파일 검증 — <strong>선언을 믿지 않고 바이트를 본다</strong>.
 *
 * <p>{@code Content-Type}과 확장자는 클라이언트가 쓰는 값이라 위조가 기본 위험이다. 실제 형식을 다시 확인하지 않으면 PDF·실행 파일이 {@code
 * image/png}이라는 이름표를 달고 버킷에 들어가고, 그것을 이미지로 여는 쪽에서야 문제가 드러난다.
 *
 * <p>픽셀 크기는 강제하지 않는다 — 표시 규격은 화면 몫이고, 서버가 리사이즈하면 원본을 잃는다.
 *
 * <p>가이드 커버(FDH-135)와 같이보기 커버(FDH-230, SD-25)가 같은 규칙을 쓴다 — 그래서 도메인이 아니라 공용 자리에 산다. 규칙은 옮기며 바꾸지 않았다.
 */
public final class CoverImageValidator {

  /** 5MB. 커버 한 장에 이보다 큰 원본을 받을 이유가 없고, 상한이 없으면 메모리 사용량이 요청자에게 달린다. */
  private static final int MAX_BYTES = 5 * 1024 * 1024;

  /** 허용 형식 3종의 매직 바이트. 값은 각 형식 규격의 시그니처 그대로다. */
  private static final byte[] JPEG = {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF};

  private static final byte[] PNG = {
    (byte) 0x89, 'P', 'N', 'G', (byte) 0x0D, (byte) 0x0A, (byte) 0x1A, (byte) 0x0A
  };

  /** WebP은 {@code RIFF} 컨테이너라 시그니처가 두 토막이다 — 앞 4바이트와 8번째부터의 {@code WEBP}. */
  private static final byte[] RIFF = {'R', 'I', 'F', 'F'};

  private static final byte[] WEBP = {'W', 'E', 'B', 'P'};

  private CoverImageValidator() {}

  /**
   * @return 바이트에서 판정한 실제 형식 — 저장소 객체 메타데이터에 이 값이 붙는다(키에 확장자가 없어 브라우저가 보는 형식이 이것 하나로 정해진다)
   * @throws CoverImageException 파일이 없거나, 허용 형식이 아니거나, 상한을 넘을 때
   */
  public static String requireSupportedImage(byte[] bytes) {
    if (bytes == null || bytes.length == 0) {
      throw CoverImageException.missingFile();
    }
    if (bytes.length > MAX_BYTES) {
      throw CoverImageException.invalidFile(
          "cover file exceeds %d bytes (was %d)".formatted(MAX_BYTES, bytes.length));
    }
    String contentType = detectContentType(bytes);
    if (contentType == null) {
      throw CoverImageException.invalidFile("cover file is not a JPEG, PNG or WebP image");
    }
    return contentType;
  }

  private static String detectContentType(byte[] bytes) {
    if (startsWith(bytes, PNG)) {
      return "image/png";
    }
    if (startsWith(bytes, JPEG)) {
      return "image/jpeg";
    }
    if (startsWith(bytes, RIFF) && bytes.length >= 12 && regionEquals(bytes, 8, WEBP)) {
      return "image/webp";
    }
    return null;
  }

  private static boolean startsWith(byte[] bytes, byte[] signature) {
    return regionEquals(bytes, 0, signature);
  }

  private static boolean regionEquals(byte[] bytes, int offset, byte[] signature) {
    return bytes.length >= offset + signature.length
        && Arrays.equals(bytes, offset, offset + signature.length, signature, 0, signature.length);
  }
}
