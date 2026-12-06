package com.yris.admin.common.contract;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * 뷰 키 파서 — 여러 화면이 같은 문자열로 뷰를 지목하므로 판정이 한 벌이어야 한다.
 *
 * <p>여기서 고정하는 것은 «무엇을 받아 주는가»의 경계다. 너무 좁으면 계약이 블록 어휘를 늘렸을 때 정상 값이 거절되고, 너무 넓으면 형태가 깨진 값이 조회를 타고 들어가
 * 빈 목록으로 돌아온다 — 후자는 «명령이 없다»로 오독된다.
 */
class ViewKeyTest {

  @Nested
  @DisplayName("읽어 낸다")
  class Parses {

    @Test
    @DisplayName("네 자리를 그대로 읽는다")
    void readsFourParts() {
      ViewKey viewKey = ViewKey.parse("21:12:ko:character-graph");

      assertThat(viewKey.animeId()).isEqualTo(21L);
      assertThat(viewKey.boundaryN()).isEqualTo(12);
      assertThat(viewKey.lang()).isEqualTo("ko");
      assertThat(viewKey.blockType()).isEqualTo("character-graph");
    }

    /** 블록 어휘를 닫힌 목록으로 검사하지 않는다 — 계약이 값을 늘리면 어드민이 정상 값을 거절하는 쪽으로 실패한다. */
    @Test
    @DisplayName("모르는 블록 종류도 그대로 받는다")
    void acceptsUnknownBlockType() {
      assertThat(ViewKey.parse("21:1:ko:future-block").blockType()).isEqualTo("future-block");
    }

    /** 대상 키와 문자열로 대조하므로 표기 차이를 여기서 접는다. */
    @Test
    @DisplayName("숫자 자리의 표기 차이는 정규 표기로 접힌다")
    void normalisesNumericParts() {
      ViewKey viewKey = ViewKey.parse("021:007:en:timeline");

      assertThat(viewKey.animeIdText()).isEqualTo("21");
      assertThat(viewKey.boundaryText()).isEqualTo("7");
    }
  }

  @Nested
  @DisplayName("거절한다")
  class Rejects {

    /**
     * 자리 수·타입·빈 자리가 어긋나는 값들.
     *
     * <p>{@code "21:1:ko:"}가 여기 있는 것이 중요하다 — 기본 분할은 끝의 빈 조각을 지워 이 값이 «세 자리»로 보이는데, 그러면 «블록을 안 적은
     * 키»가 «자리 수가 모자란 키»와 같은 사유로 접힌다. 어느 쪽이든 거절이지만 그 이유가 사람에게 다르게 읽힌다.
     */
    @ParameterizedTest(name = "[{index}] {0}")
    @ValueSource(
        strings = {
          "21:ko",
          "21:1:ko:episode-summary:extra",
          "21:1:ko:",
          "21::ko:episode-summary",
          "abc:1:ko:episode-summary",
          "21:0:ko:episode-summary",
          "21:-1:ko:episode-summary",
          "0:1:ko:episode-summary"
        })
    @DisplayName("형태가 어긋난 값")
    void rejectsMalformedKeys(String raw) {
      assertThatThrownBy(() -> ViewKey.parse(raw)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("빈 값")
    void rejectsBlank() {
      assertThatThrownBy(() -> ViewKey.parse(null)).isInstanceOf(IllegalArgumentException.class);
      assertThatThrownBy(() -> ViewKey.parse("  ")).isInstanceOf(IllegalArgumentException.class);
    }
  }

  /**
   * 왕복이 항등이어야 한다 — 작품 게시(FDH-183)가 반대 방향을 열면서 생긴 요구다.
   *
   * <p>업로드 대상 목록이 이 문자열을 화면에 내리고 화면은 그것을 다시 이 파서에 넣는다. 두 방향이 갈리면 서버가 낸 키를 서버가 거절하거나, 같은 뷰가 두 문자열로
   * 불린다.
   */
  @Nested
  @DisplayName("직렬화")
  class Serialization {

    @Test
    @DisplayName("읽고 다시 쓰면 원문과 같다")
    void parseThenSerializeIsIdentity() {
      String raw = "21:12:ko:episode-summary";

      assertThat(ViewKey.parse(raw).serialize()).isEqualTo(raw);
    }

    @Test
    @DisplayName("쓰고 다시 읽으면 네 자리가 전부 보존된다")
    void serializeThenParsePreservesEveryPart() {
      ViewKey key = new ViewKey(21, 12, "en", "clue-board");

      ViewKey roundTripped = ViewKey.parse(key.serialize());

      assertThat(roundTripped).isEqualTo(key);
      assertThat(roundTripped.animeId()).isEqualTo(21);
      assertThat(roundTripped.boundaryN()).isEqualTo(12);
      assertThat(roundTripped.lang()).isEqualTo("en");
      assertThat(roundTripped.blockType()).isEqualTo("clue-board");
    }

    /** 파서가 접는 표기 차이는 쓰는 쪽도 같게 접어야 한다 — 아니면 같은 뷰가 두 문자열을 갖는다. */
    @Test
    @DisplayName("파서가 접는 표기 차이를 직렬화도 같게 접는다")
    void serializationNormalisesTheSameWayTheParserDoes() {
      assertThat(ViewKey.parse(" 021 : 12 : ko : episode-summary ").serialize())
          .isEqualTo("21:12:ko:episode-summary");
    }
  }
}
