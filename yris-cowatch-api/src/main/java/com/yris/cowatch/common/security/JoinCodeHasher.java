package com.yris.cowatch.common.security;

import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Component;

/**
 * 비번방 입장 코드 해시(BCrypt) — 라이브러리 타입이 드러나는 곳을 이 클래스 하나로 가둔다.
 *
 * <p>코스트는 10 고정이다. 코드는 20자 ASCII 이하라 BCrypt의 72바이트 한계와 무관하다. 대조는 저장 해시의 접두가 들고 있는 코스트를 그대로 따른다.
 */
@Component
public class JoinCodeHasher {

  /** BCrypt 코스트 — 대조 한 번이 수십 ms라 입장 요청 안에서 감당할 만하다. */
  static final int COST = 10;

  private final BCryptPasswordEncoder encoder = new BCryptPasswordEncoder(COST);

  /**
   * @param code 형식 검사를 통과한 입장 코드
   * @return BCrypt 해시({@code $2a$10$…})
   */
  public String hash(String code) {
    return encoder.encode(code);
  }

  /**
   * @param code 입력된 입장 코드
   * @param hash 저장된 해시
   * @return 맞으면 true
   */
  public boolean matches(String code, String hash) {
    return encoder.matches(code, hash);
  }
}
