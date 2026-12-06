package com.yris.admin.common.image;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.yris.admin.common.exception.CoverImageException;
import com.yris.admin.common.exception.ErrorCode;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 커버 파일 검증 — 선언이 아니라 <strong>바이트</strong>를 본다.
 *
 * <p>가장 중요한 케이스는 «PNG라고 선언한 PDF»다. 선언만 믿으면 그 파일이 버킷에 들어가고, 이미지로 여는 쪽에서야 문제가 드러난다 — 그 시점에는 이미 키가 박혀
 * 있다.
 */
class CoverImageValidatorTest {

  private static final byte[] PNG_HEADER = {
    (byte) 0x89, 'P', 'N', 'G', (byte) 0x0D, (byte) 0x0A, (byte) 0x1A, (byte) 0x0A, 0, 0
  };

  @Test
  @DisplayName("PNG·JPEG·WebP은 실제 형식으로 판정돼 통과한다")
  void acceptsSupportedFormats() {
    assertThat(CoverImageValidator.requireSupportedImage(PNG_HEADER)).isEqualTo("image/png");
    assertThat(
            CoverImageValidator.requireSupportedImage(
                new byte[] {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, 0}))
        .isEqualTo("image/jpeg");
    assertThat(CoverImageValidator.requireSupportedImage(webp())).isEqualTo("image/webp");
  }

  @Test
  @DisplayName("파일이 아예 없으면 missing-required-field — «안 골랐다»는 «못 쓰는 파일»과 다르다")
  void rejectsAbsentFile() {
    assertSlug(null, ErrorCode.MISSING_REQUIRED_FIELD).hasMessage("file");
    assertSlug(new byte[0], ErrorCode.MISSING_REQUIRED_FIELD);
  }

  /** 확장자·헤더 위조는 업로드 경로의 기본 위험이라, 선언을 믿지 않는 것이 이 검증의 존재 이유다. */
  @Test
  @DisplayName("이미지가 아닌 바이트는 형식 선언과 무관하게 걸린다")
  void rejectsNonImageBytesRegardlessOfDeclaredType() {
    assertSlug("%PDF-1.7\n".getBytes(StandardCharsets.UTF_8), ErrorCode.INVALID_COVER_FILE);
  }

  @Test
  @DisplayName("RIFF 컨테이너여도 WEBP이 아니면 걸린다")
  void rejectsNonWebpRiffContainer() {
    byte[] wav = webp();
    wav[8] = 'W';
    wav[9] = 'A';
    wav[10] = 'V';
    wav[11] = 'E';

    assertSlug(wav, ErrorCode.INVALID_COVER_FILE);
  }

  @Test
  @DisplayName("5MB를 넘으면 걸린다")
  void rejectsOversizedFile() {
    byte[] oversized = new byte[5 * 1024 * 1024 + 1];
    System.arraycopy(PNG_HEADER, 0, oversized, 0, PNG_HEADER.length);

    assertSlug(oversized, ErrorCode.INVALID_COVER_FILE);
  }

  private static byte[] webp() {
    byte[] bytes = new byte[16];
    System.arraycopy(new byte[] {'R', 'I', 'F', 'F'}, 0, bytes, 0, 4);
    System.arraycopy(new byte[] {'W', 'E', 'B', 'P'}, 0, bytes, 8, 4);
    return bytes;
  }

  private static org.assertj.core.api.AbstractThrowableAssert<?, ? extends Throwable> assertSlug(
      byte[] bytes, ErrorCode expected) {
    return assertThatThrownBy(() -> CoverImageValidator.requireSupportedImage(bytes))
        .isInstanceOfSatisfying(
            CoverImageException.class,
            exception -> assertThat(exception.getErrorCode()).isEqualTo(expected));
  }
}
