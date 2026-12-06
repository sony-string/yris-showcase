package com.yris.core.common.web;

import static org.assertj.core.api.Assertions.assertThat;

import com.yris.core.common.Language;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

/** {@code Accept-Language} 해석 — 케이스 9~11·12·13의 헤더 쪽 절반. */
class AcceptLanguagesTest {

  @Nested
  @DisplayName("가입 국가")
  class Country {

    @Test
    @DisplayName("q가 낮아도 지역을 가진 첫 태그의 지역을 쓴다")
    void picksFirstTagCarryingARegion() {
      // 케이스 9 — en이 q=1.0으로 앞서지만 지역이 없다. 지역을 가진 태그가 국가의 유일한 원천이다.
      assertThat(AcceptLanguages.countryOf("en,ko-KR;q=0.8")).isEqualTo("KR");
    }

    @Test
    @DisplayName("소문자 지역은 대문자로 정규화한다")
    void normalizesRegionToUpperCase() {
      assertThat(AcceptLanguages.countryOf("ko-kr")).isEqualTo("KR");
    }

    @ParameterizedTest(name = "[{index}] {0}")
    @NullSource
    @ValueSource(strings = {"", "en", "es-419", "!!!", "ko;q=nope"})
    @DisplayName("지역이 없거나 영문 2자가 아니거나 헤더가 깨졌으면 ZZ다")
    void fallsBackToUnknownCountry(String header) {
      // es-419는 지역이 UN M.49 숫자다 — 국가 칸에 넣으면 선택란에 없는 값이 저장된다.
      assertThat(AcceptLanguages.countryOf(header)).isEqualTo("ZZ");
    }
  }

  @Nested
  @DisplayName("발급 언어")
  class IssuingLanguage {

    @ParameterizedTest(name = "[{index}] {0}")
    @ValueSource(strings = {"ko-KR,en;q=0.9", "ko", "en;q=0.9,ko-KR;q=0.1"})
    @DisplayName("한국어 태그가 하나라도 있으면 ko다")
    void detectsKorean(String header) {
      assertThat(AcceptLanguages.languageOf(header)).isEqualTo(Language.KO);
    }

    @ParameterizedTest(name = "[{index}] {0}")
    @NullSource
    @ValueSource(strings = {"", "en-US", "ja", "!!!"})
    @DisplayName("그 밖의 언어·헤더 부재·파싱 실패는 en이다")
    void fallsBackToEnglish(String header) {
      assertThat(AcceptLanguages.languageOf(header)).isEqualTo(Language.EN);
    }
  }
}
