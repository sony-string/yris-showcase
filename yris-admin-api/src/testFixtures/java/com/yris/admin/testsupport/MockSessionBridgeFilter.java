package com.yris.admin.testsupport;

import jakarta.servlet.Filter;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletRequest;
import jakarta.servlet.ServletResponse;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import java.io.IOException;
import java.util.Arrays;
import java.util.Collections;
import java.util.stream.Stream;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.core.Ordered;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.session.Session;
import org.springframework.session.SessionRepository;
import org.springframework.session.web.http.CookieSerializer;
import org.springframework.session.web.http.SessionRepositoryFilter;

/**
 * MockMvc 요청에 심은 {@link MockHttpSession}을 실제 세션 저장소로 옮기고, 그 세션을 가리키는 쿠키를 단 요청으로 바꾼다.
 *
 * <p>세션은 Spring Session이 쿠키로만 찾는다(SD-5). {@code
 * .session(AdminSessionTestSupport.authenticatedSession())}로 심은 세션은 그대로면 보이지 않아 통합 테스트가 전부 401이 된다.
 * 이 필터가 세션 필터보다 먼저 돌아 그 속성을 저장소에 저장하고 쿠키를 붙이므로, 통합 테스트가 운영과 같은 저장소 경로(Redis)를 그대로 탄다.
 *
 * <p>쿠키는 컨텍스트의 {@link CookieSerializer}로 만든다 — 이름을 적어 두지 않는다. 내장 서버 없는 MOCK 환경에서 Boot는 직렬화기를 서블릿
 * 컨텍스트 설정으로 만들어 이름이 운영({@code ADMIN_SESSION})과 갈리기 때문이다. 직렬화기가 쓴 쿠키를 그대로 실으면 어느 환경이든 세션 필터가 읽는 쿠키와
 * 같다.
 *
 * <p>실제 HTTP 요청에는 컨테이너 세션이 없어 아무 일도 하지 않는다.
 */
public final class MockSessionBridgeFilter implements Filter, Ordered {

  private final ObjectProvider<SessionRepository<Session>> sessionRepository;
  private final ObjectProvider<CookieSerializer> cookieSerializer;

  public MockSessionBridgeFilter(
      ObjectProvider<SessionRepository<Session>> sessionRepository,
      ObjectProvider<CookieSerializer> cookieSerializer) {
    this.sessionRepository = sessionRepository;
    this.cookieSerializer = cookieSerializer;
  }

  @Override
  public int getOrder() {
    return SessionRepositoryFilter.DEFAULT_ORDER - 1;
  }

  @Override
  public void doFilter(ServletRequest request, ServletResponse response, FilterChain chain)
      throws IOException, ServletException {
    if (request instanceof HttpServletRequest http
        && http.getSession(false) instanceof MockHttpSession planted) {
      chain.doFilter(new WithSessionCookie(http, store(planted, http)), response);
      return;
    }
    chain.doFilter(request, response);
  }

  private Cookie store(MockHttpSession planted, HttpServletRequest request) {
    SessionRepository<Session> repository = sessionRepository.getObject();
    Session session = repository.createSession();
    for (String name : Collections.list(planted.getAttributeNames())) {
      session.setAttribute(name, planted.getAttribute(name));
    }
    repository.save(session);

    MockHttpServletResponse scratch = new MockHttpServletResponse();
    cookieSerializer
        .getObject()
        .writeCookieValue(new CookieSerializer.CookieValue(request, scratch, session.getId()));
    return scratch.getCookies()[0];
  }

  private static final class WithSessionCookie extends HttpServletRequestWrapper {

    private final Cookie sessionCookie;

    WithSessionCookie(HttpServletRequest request, Cookie sessionCookie) {
      super(request);
      this.sessionCookie = sessionCookie;
    }

    @Override
    public Cookie[] getCookies() {
      Cookie[] original = super.getCookies();
      return Stream.concat(
              original == null ? Stream.empty() : Arrays.stream(original), Stream.of(sessionCookie))
          .toArray(Cookie[]::new);
    }
  }
}
