package com.yris.core.progress;

import com.yris.core.common.security.AccessTokenAuthenticationFilter;
import jakarta.servlet.Filter;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;

/**
 * 컨트롤러 슬라이스에서 "인증된 요청"을 만든다.
 *
 * <p>실제 인증 필터는 {@code @Configuration}에 있어 {@code @WebMvcTest}가 끌어오지 않는다(의도 — 인증과 무관한 컨트롤러 테스트가 토큰
 * 배선에 묶이지 않게). 그래서 슬라이스에서는 인증이 필요한 엔드포인트가 무조건 401이 되는데, 그러면 성공 경로를 슬라이스에서 검증할 수 없다.
 *
 * <p>여기서는 <b>헤더가 있을 때만</b> 사용자 식별자를 심는 필터를 둔다 — 같은 테스트 클래스에서 인증·미인증 경로를 모두 태우기 위해서다. 심는 속성 키는 실제
 * 필터가 쓰는 것과 같은 값이라(클래스 FQCN) 리졸버가 그대로 읽는다.
 */
@TestConfiguration
public class AuthenticatedRequestConfig {

  public static final long USER_ID = 7L;
  public static final String HEADER = "X-Test-Authenticated-User";

  private static final String ATTRIBUTE = AccessTokenAuthenticationFilter.class.getName();

  @Bean
  public Filter testAuthenticationFilter() {
    return (request, response, chain) -> {
      String header = ((HttpServletRequest) request).getHeader(HEADER);
      if (header != null) {
        request.setAttribute(ATTRIBUTE, Long.valueOf(header));
      }
      chain.doFilter(request, response);
    };
  }
}
