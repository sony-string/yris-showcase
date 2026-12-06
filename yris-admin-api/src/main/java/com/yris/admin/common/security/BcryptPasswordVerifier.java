package com.yris.admin.common.security;

import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;

/**
 * bcrypt 검증기. 라이브러리 타입이 드러나는 곳을 이 클래스 하나로 가둔다.
 *
 * <p>코스트를 앱이 정하지 않는다 — 저장된 해시 문자열의 접두가 이미 코스트를 들고 있고, 검증은 그것을 그대로 따라간다. 앱 설정에 코스트가 없는 것은 누락이 아니라
 * 해시를 만드는 쪽(운영자)이 그 값을 쥔다는 뜻이며, 값이 10으로 묶이는 것은 계정 표의 CHECK 제약이 강제한다.
 *
 * <p>인증 프레임워크를 들이지 않고 해싱 모듈만 쓴다 — 필요한 것이 검증 함수 하나뿐이라 필터체인·자동설정이 따라올 이유가 없다.
 */
@Component
public class BcryptPasswordVerifier implements PasswordVerifier {

  /** 생성 인자(코스트)는 검증에 쓰이지 않는다 — 검증은 저장 해시의 접두를 따른다. */
  private final PasswordEncoder delegate = new BCryptPasswordEncoder();

  @Override
  public boolean matches(String rawPassword, String storedHash) {
    return delegate.matches(rawPassword, storedHash);
  }
}
