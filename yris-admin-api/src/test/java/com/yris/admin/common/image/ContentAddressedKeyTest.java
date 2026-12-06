package com.yris.admin.common.image;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 키가 <strong>콘텐츠 주소</strong>인가 — 재업로드 동작 전체가 이 성질에 얹혀 있다.
 *
 * <p>같은 바이트가 같은 키를 내지 않으면 재업로드가 같은 자리를 덮지 않고 객체만 쌓인다. 다른 바이트가 같은 키를 내면 그보다 나쁘다 — 커버를 바꿨는데 옛 이미지가
 * 그대로 보인다.
 */
class ContentAddressedKeyTest {

  private static final byte[] BYTES = "cover-bytes".getBytes(StandardCharsets.UTF_8);

  @Test
  @DisplayName("같은 바이트는 언제나 같은 키를 낸다")
  void isDeterministic() {
    assertThat(ContentAddressedKey.of("cover/7/cover", BYTES))
        .isEqualTo(ContentAddressedKey.of("cover/7/cover", BYTES));
  }

  @Test
  @DisplayName("바이트가 다르면 키도 다르다")
  void differsByContent() {
    assertThat(ContentAddressedKey.of("cover/7/cover", BYTES))
        .isNotEqualTo(
            ContentAddressedKey.of("cover/7/cover", "other".getBytes(StandardCharsets.UTF_8)));
  }

  @Test
  @DisplayName("같은 바이트라도 작품이 다르면 키가 다르다 — 몸통이 키의 일부다")
  void keepsKeyStem() {
    assertThat(ContentAddressedKey.of("cover/7/cover", BYTES))
        .isNotEqualTo(ContentAddressedKey.of("cover/8/cover", BYTES));
  }

  /**
   * 형식은 파이프라인이 정한 것을 그대로 따른다 — 16자 해시 + {@code .img} 고정.
   *
   * <p>확장자를 쓰지 않는 것은 브라우저가 보는 형식을 객체 메타데이터로 보내기 때문이고, 해시가 요건인 것은 <strong>추측 불가</strong> 때문이다(등록 직후
   * 작품은 게시가 닫혀 있어, 키가 조립 가능하면 미공개 작품의 존재가 샌다).
   */
  @Test
  @DisplayName("파이프라인이 정한 형식 그대로다 — <몸통>.<해시16>.img")
  void followsPipelineKeyFormat() {
    assertThat(ContentAddressedKey.of("cover/7/cover", BYTES))
        .matches("cover/7/cover\\.[0-9a-f]{16}\\.img");
  }
}
