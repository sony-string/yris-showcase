package com.yris.core.common.web;

import com.yris.core.common.Language;
import java.util.List;
import java.util.Locale;

/**
 * {@code Accept-Language} 헤더 해석 — 표시 언어와 국가를 뽑는다.
 *
 * <p>헤더를 읽는 곳은 웹 경계뿐이고, 서비스는 해석 결과만 받는다. 파서를 한 곳에 둔 이유는 두 컨트롤러(가입·프로필)가 같은 헤더에서 각자 답을 내면 같은 사용자가
 * 화면마다 다른 기본값을 보기 때문이다.
 *
 * <p>헤더가 깨져 있어도 예외를 내지 않는다 — 여기서 나오는 값은 전부 <b>기본값</b>이고, 기본값을 못 정한 것이 요청을 실패시킬 이유가 되지 않는다.
 */
public final class AcceptLanguages {

  /** 국가를 유추하지 못했을 때의 값 — ISO 3166-1이 사용자 지정으로 남겨 둔 구간이다. */
  public static final String UNKNOWN_COUNTRY = "ZZ";

  private static final int COUNTRY_CODE_LENGTH = 2;
  private static final String KOREAN_PREFIX = "ko";

  private AcceptLanguages() {}

  /**
   * 가입 시 채우는 국가 — q 내림차순으로 훑어 지역 서브태그가 영문 2자인 첫 태그를 쓴다.
   *
   * <p>{@code es-419}처럼 지역이 숫자(UN M.49)인 태그는 건너뛴다. ISO 3166-1 알파-2가 아닌 값을 국가 칸에 넣으면 프로필 화면의 국가 선택란에
   * 없는 값이 저장되고, 내부 지표의 국가 분포도 그만큼 어긋난다.
   *
   * @return 대문자 2자, 유추 불가·헤더 부재·파싱 실패면 {@link #UNKNOWN_COUNTRY}
   */
  public static String countryOf(String acceptLanguage) {
    return ranges(acceptLanguage).stream()
        .map(range -> Locale.forLanguageTag(range).getCountry())
        .filter(AcceptLanguages::isAlpha2)
        .findFirst()
        .map(country -> country.toUpperCase(Locale.ROOT))
        .orElse(UNKNOWN_COUNTRY);
  }

  /**
   * 표시·발급 언어 — 태그 중 하나라도 한국어면 한국어, 아니면 영어다.
   *
   * <p>지원하지 않는 언어를 영어로 떨어뜨리는 것은 FE의 브라우저 언어 감지와 같은 규칙이다.
   *
   * @deprecated 새 코드는 {@link com.yris.core.common.web.language.RequestLanguage}로 받는다 — 헤더가 없거나 깨졌을
   *     때 영어로 끝내지 않고 화면 표시 언어·{@code ?lang=}으로 넘어간다. 가입은 아직 이 메서드를 쓴다.
   */
  @Deprecated
  public static Language languageOf(String acceptLanguage) {
    boolean korean =
        ranges(acceptLanguage).stream()
            .anyMatch(range -> range.toLowerCase(Locale.ROOT).startsWith(KOREAN_PREFIX));
    return korean ? Language.KO : Language.EN;
  }

  /** q 내림차순으로 정렬된 언어 범위. 헤더가 없거나 깨졌으면 빈 목록이다. */
  private static List<String> ranges(String acceptLanguage) {
    if (acceptLanguage == null || acceptLanguage.isBlank()) {
      return List.of();
    }
    try {
      return Locale.LanguageRange.parse(acceptLanguage).stream()
          .map(Locale.LanguageRange::getRange)
          .toList();
    } catch (IllegalArgumentException malformedHeader) {
      return List.of();
    }
  }

  private static boolean isAlpha2(String country) {
    return country.length() == COUNTRY_CODE_LENGTH && country.chars().allMatch(Character::isLetter);
  }
}
