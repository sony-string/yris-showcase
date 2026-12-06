package com.yris.core.common.web.language;

import static org.assertj.core.api.Assertions.assertThat;

import com.yris.core.common.Language;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

/** 요청 언어 판정 순서 — SPEC-FDH-392-nickname-api 케이스 5~7. */
class RequestLanguagesTest {

  @ParameterizedTest(name = "[{index}] {0} → {1}")
  @CsvSource(
      delimiter = '|',
      value = {
        "ko-KR,ko;q=0.9 | KO",
        "en-US,ko;q=0.5 | KO",
        "en-US,en;q=0.9 | EN",
        "ja-JP          | EN",
        "*              | EN",
        "ko;q=0         | EN"
      })
  @DisplayName("케이스 5 — Accept-Language가 읽히면 한국어 태그가 있을 때 한국어, 아니면 지원하지 않는 언어뿐이어도 영어로 끝낸다")
  void decidesByAcceptLanguageFirst(String acceptLanguage, Language expected) {
    // 뒤 두 단계에 반대 언어를 실어, 헤더가 정했는지 다음 단계로 넘어갔는지를 가른다. ko;q=0은 「한국어는 받지 않음」이다.
    String other = expected == Language.KO ? "en" : "ko";

    assertThat(RequestLanguages.resolve(acceptLanguage, other, other)).isEqualTo(expected);
  }

  @ParameterizedTest(name = "[{index}] {0}")
  @NullSource
  @ValueSource(strings = {"", " ", "%%%", "ko;q=nope"})
  @DisplayName("케이스 6 — Accept-Language가 없거나 비었거나 깨졌을 때만 화면 표시 언어로 넘어간다")
  void fallsThroughToDisplayLanguage(String acceptLanguage) {
    assertThat(RequestLanguages.resolve(acceptLanguage, "ko", "en")).isEqualTo(Language.KO);
  }

  @ParameterizedTest(name = "[{index}] 표시 언어={0} · lang={1} → {2}")
  @CsvSource(
      delimiter = '|',
      value = {
        "KO  | en    | KO",
        "ja  | ko    | EN",
        "''  | ko    | KO",
        "%%% | ko    | KO",
        "    | ko-KR | KO",
        "    | ja    | EN",
        "    |       | EN"
      })
  @DisplayName("케이스 7 — 표시 언어와 lang도 같은 규칙이다 — 지원하지 않는 언어면 영어로 끝내고, 없거나 깨졌을 때만 다음 단계, 끝은 영어다")
  void readsDisplayLanguageThenLangThenEnglish(
      String displayLanguage, String lang, Language expected) {
    assertThat(RequestLanguages.resolve(null, displayLanguage, lang)).isEqualTo(expected);
  }
}
