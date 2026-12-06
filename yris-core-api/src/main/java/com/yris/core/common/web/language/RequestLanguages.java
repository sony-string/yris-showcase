package com.yris.core.common.web.language;

import com.yris.core.common.Language;
import com.yris.core.common.web.YrisHeaders;
import java.util.Locale;
import java.util.Optional;

/**
 * 요청 언어 판정 — 요청에 실린 값으로 한국어·영어 중 하나를 고른다. 단계와 「다음 단계로 넘기는 조건」을 이 클래스 한 곳에 둔다.
 *
 * <ol>
 *   <li>{@code Accept-Language}
 *   <li>화면 표시 언어 헤더 {@link YrisHeaders#DISPLAY_LANGUAGE}
 *   <li>쿼리 {@code lang}
 *   <li>영어
 * </ol>
 *
 * <p>세 값을 모두 언어 태그(목록)로 같은 규칙으로 읽는다: 한국어 태그가 하나라도 있으면 한국어, 아니면 영어다 — 지원하지 않는 언어(예: {@code
 * ja}·{@code *})뿐이어도 영어로 끝낸다. 값이 없거나 비었거나 언어 태그로 읽히지 않을 때만 다음 단계로 넘어간다. q가 0인 태그는 「받지 않음」이라 세지 않는다.
 *
 * <p>「한국어 태그가 하나라도 있으면 한국어」는 웹의 브라우저 언어 감지와 같은 규칙이다 — 둘이 갈리면 같은 사람이 화면과 서버 기본값에서 다른 언어를 본다.
 *
 * <p>패키지 밖에 열지 않는다 — 바깥은 {@link RequestLanguage}로 해석값만 받아, 헤더 문자열이 서비스로 내려가지 않는다.
 */
final class RequestLanguages {

  private static final String KOREAN = "ko";

  private RequestLanguages() {}

  /**
   * @param acceptLanguage {@code Accept-Language} 원문(없으면 null)
   * @param displayLanguage 화면 표시 언어 헤더 원문(없으면 null)
   * @param lang 쿼리 {@code lang} 원문(없으면 null)
   */
  static Language resolve(String acceptLanguage, String displayLanguage, String lang) {
    return languageOf(acceptLanguage)
        .or(() -> languageOf(displayLanguage))
        .or(() -> languageOf(lang))
        .orElse(Language.EN);
  }

  /** 한 단계의 판정 — 값이 없거나 언어 태그로 읽히지 않으면 비어 있다(다음 단계). */
  private static Optional<Language> languageOf(String tags) {
    if (tags == null || tags.isBlank()) {
      return Optional.empty();
    }
    try {
      boolean korean =
          Locale.LanguageRange.parse(tags).stream()
              .filter(range -> range.getWeight() > 0)
              .anyMatch(
                  range -> Locale.forLanguageTag(range.getRange()).getLanguage().equals(KOREAN));
      return Optional.of(korean ? Language.KO : Language.EN);
    } catch (IllegalArgumentException malformed) {
      return Optional.empty();
    }
  }
}
