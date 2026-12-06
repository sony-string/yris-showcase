package com.yris.core.users.nickname;

import java.security.SecureRandom;

/**
 * 식별 코드 발급 — 서버 발급 전용이다.
 *
 * <p>값은 <b>난수 6자리</b>뿐이고 국가는 들어가지 않는다. 접두를 뺀 것은 같은 국가가 {@code country_code} 컬럼과 코드 앞 두 글자 두 곳에 적히는데
 * 둘을 묶는 제약이 없어, 국가만 고치는 저장 경로에서 두 값이 조용히 갈라지기 때문이다.
 *
 * <p>저장은 숫자({@code BIGINT})이고 표시는 0을 채운 문자열이다. 그 변환은 {@link #format(long)} 하나뿐이다 — 다른 경로가 제 나름대로
 * 문자열을 만들면 같은 사용자의 코드가 화면마다 달라진다.
 *
 * <p>닉네임 자체는 중복을 허용하고 유일성은 {@code UNIQUE (nickname, nickname_code)} 조합이 담보한다 — 그래서 이 값은 전역 유일일 필요가
 * 없고, 충돌은 재발급으로 흡수한다(재시도 루프는 {@code UserProfileService}).
 */
public final class NicknameCodes {

  private static final SecureRandom RANDOM = new SecureRandom();
  private static final int BOUND = 1_000_000;

  private NicknameCodes() {}

  /** 0 이상 999,999 이하의 난수 하나. */
  public static int issue() {
    return RANDOM.nextInt(BOUND);
  }

  /** 표시용 0 채움 — 저장값 {@code 123}이 {@code 000123}이 된다. */
  public static String format(long code) {
    return "%06d".formatted(code);
  }
}
