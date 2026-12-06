package com.yris.cowatch.tierlist.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.awt.Color;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.List;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 미리보기 그림 — SPEC-FDH-392-og-page 케이스 9·14. */
class TierOgImageRendererTest {

  private final TierOgImageRenderer renderer = new TierOgImageRenderer();

  static BufferedImage poster(String name) throws IOException {
    try (InputStream in = TierOgImageRendererTest.class.getResourceAsStream("/tierlist/" + name)) {
      BufferedImage image = ImageIO.read(in);
      assertThat(image).as(name).isNotNull();
      return image;
    }
  }

  @Test
  @DisplayName("WebP와 JPEG 포스터를 섞어도 1200×630 PNG에 순서대로 모두 그린다")
  void drawsWebpAndJpegPosters() throws IOException {
    byte[] png =
        renderer.render("가을 신작", List.of(poster("poster-red.webp"), poster("poster-blue.jpg")));

    BufferedImage image = ImageIO.read(new ByteArrayInputStream(png));
    assertThat(image.getWidth()).isEqualTo(1200);
    assertThat(image.getHeight()).isEqualTo(630);
    // 줄 머리 「S」 오른쪽부터 180×270 칸 — 첫 칸 가운데 (266, 367), 둘째 칸 가운데 (458, 367)
    Color first = new Color(image.getRGB(266, 367));
    Color second = new Color(image.getRGB(458, 367));
    assertThat(first.getRed()).isGreaterThan(first.getBlue() + 100);
    assertThat(second.getBlue()).isGreaterThan(second.getRed() + 100);
  }

  @Test
  @DisplayName("한 줄에 들어가는 제목은 한 줄 그대로다")
  void keepsShortTitle() {
    assertThat(renderer.titleLines("  2025 가을 신작 티어표 ")).containsExactly("2025 가을 신작 티어표");
  }

  @Test
  @DisplayName("띄어쓴 40자 제목은 띄어쓰기에서 줄을 바꿔 2줄에 담는다")
  void wrapsAtSpaces() {
    String title = "올해 본 애니 전부 줄 세워 보는 끝없는 티어표의 두 번째 이야기 완결판";

    List<String> lines = renderer.titleLines(title);

    assertThat(title).hasSize(40);
    assertThat(lines).hasSize(2);
    assertThat(lines.get(0) + " " + lines.get(1)).isEqualTo(title);
  }

  @Test
  @DisplayName("띄어쓰기 없는 40자 제목은 글자 사이에서 바꿔 2줄에 담는다")
  void breaksLongWordBetweenCharacters() {
    String title = "가".repeat(40);

    List<String> lines = renderer.titleLines(title);

    assertThat(lines).hasSize(2);
    assertThat(lines.get(0) + lines.get(1)).isEqualTo(title);
  }

  @Test
  @DisplayName("긴 단어 때문에 2줄을 넘는 40자 제목은 2줄째 끝을 말줄임한다")
  void ellipsizesOverflow() {
    String word = "가나다라마바사아자차카타파하";
    String title = word + " " + word + " " + word.substring(0, 10);

    List<String> lines = renderer.titleLines(title);

    assertThat(title).hasSize(40);
    assertThat(lines).hasSize(2);
    assertThat(lines.get(0)).isEqualTo(word);
    assertThat(lines.get(1)).startsWith(word + " ").endsWith("…");
  }
}
