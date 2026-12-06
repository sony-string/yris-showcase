package com.yris.core.common.web;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.http.HttpHeaders;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.util.WebUtils;

/**
 * {@code /v1} 요청마다 방문자 번호를 정한다 — 쿠키 → 헤더 → 새 번호 (ARCH-FDH-12 LD-26 · §5.6).
 *
 * <p>쿠키를 헤더보다 먼저 보는 것은 헤더는 스크립트가 고를 수 있기 때문이다(SD-25). 헤더는 쿠키가 지워진 브라우저가 저장해 둔 번호를 되살리는 길이다.
 *
 * <p>정한 번호와 그 출처는 요청 속성({@link YrisHeaders#VISITOR_ID_ATTRIBUTE}·{@link
 * YrisHeaders#VISITOR_SOURCE_ATTRIBUTE})과 응답 헤더에 둔다. DB에 저장하지 않고 운영 로그에도 싣지 않는다 — 이용 사건 줄(로거 {@code
 * yris.event})에만 실린다. 응답 헤더는 {@code chain.doFilter} <b>앞에</b> 싣는다: 뒤에 서는 필터(레이트리밋의 429)가 응답을 일찍
 * 커밋하면 그 뒤에는 헤더를 더할 수 없다. 회원 요청에도 같다 — 로그아웃 뒤에도 같은 번호가 이어진다.
 */
public class VisitorIdFilter extends OncePerRequestFilter {

  /** CORS(맨 앞) 다음, 인증(100) 앞 — 일찍 쓰이는 응답(429 · 401)에도 번호가 실린다. */
  public static final int FILTER_ORDER = 50;

  /**
   * 8-4-4-4-12 16진만 받는다. {@link UUID#fromString}만으로 검사하지 않는 이유: 그 메서드는 {@code 1-2-3-4-5} 같은 짧은 묶음도
   * 앞을 0으로 채워 받아 준다. 그러면 서로 다른 문자열이 같은 번호가 되어, 브라우저가 저장한 값과 서버가 기록한 값이 어긋나도 알 수 없다.
   */
  private static final Pattern UUID_TEXT =
      Pattern.compile(
          "^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$");

  private final boolean secureCookie;

  public VisitorIdFilter(boolean secureCookie) {
    this.secureCookie = secureCookie;
  }

  @Override
  protected void doFilterInternal(
      HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
      throws ServletException, IOException {
    Cookie cookie = WebUtils.getCookie(request, VisitorCookies.NAME);
    Optional<UUID> fromCookie = parse(cookie == null ? null : cookie.getValue());
    Optional<UUID> fromHeader =
        fromCookie.isPresent()
            ? Optional.empty()
            : parse(request.getHeader(YrisHeaders.VISITOR_ID));
    UUID visitorId = fromCookie.or(() -> fromHeader).orElseGet(UUID::randomUUID);
    VisitorIdSource source =
        fromCookie.isPresent()
            ? VisitorIdSource.COOKIE
            : fromHeader.isPresent() ? VisitorIdSource.HEADER : VisitorIdSource.NEW;

    request.setAttribute(YrisHeaders.VISITOR_ID_ATTRIBUTE, visitorId);
    request.setAttribute(YrisHeaders.VISITOR_SOURCE_ATTRIBUTE, source);
    fromCookie
        .flatMap(
            cookieId ->
                parse(request.getHeader(YrisHeaders.VISITOR_ID))
                    .filter(headerId -> !headerId.equals(cookieId)))
        .ifPresent(
            previous -> request.setAttribute(YrisHeaders.PREVIOUS_VISITOR_ID_ATTRIBUTE, previous));
    response.setHeader(YrisHeaders.VISITOR_ID, visitorId.toString());
    if (fromCookie.isEmpty()) {
      response.addHeader(
          HttpHeaders.SET_COOKIE, VisitorCookies.issue(visitorId, secureCookie).toString());
    }
    filterChain.doFilter(request, response);
  }

  /** 형식이 틀린 값은 오류가 아니라 「없음」이다 — 소문자로 접는다. 이용 사건 기록기도 이 규칙으로 {@code /v1} 밖 요청의 헤더 번호를 읽는다. */
  public static Optional<UUID> parse(String raw) {
    if (raw == null || !UUID_TEXT.matcher(raw).matches()) {
      return Optional.empty();
    }
    return Optional.of(UUID.fromString(raw.toLowerCase(Locale.ROOT)));
  }
}
