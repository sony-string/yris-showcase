package com.yris.admin.common.security;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import java.time.Instant;
import java.util.Optional;

/**
 * 서버 세션을 읽고 쓰는 유일한 창구.
 *
 * <p>협력자가 없는 정적 유틸리티다. 세션 취급을 빈으로 만들면 인증 인터셉터가 그 빈을 요구하고, 인터셉터는 {@code WebMvcConfigurer}를 거쳐 등록되므로
 * 결국 모든 컨트롤러 슬라이스 테스트가 그 배선까지 함께 띄워야 한다.
 *
 * <p><strong>세션을 만드는 곳은 {@link #issue}뿐이다.</strong> 다른 경로는 전부 {@code getSession(false)}로 읽기만 한다 —
 * 무인자 {@code getSession()}은 검사하러 들어온 요청에 빈 세션을 만들어 주므로 쓰지 않는다.
 */
public final class AdminSession {

  /** 세션 속성 이름. 테스트가 유효한 세션을 심을 때도 이 이름을 쓴다. */
  public static final String ACCOUNT_ID = "accountId";

  public static final String ISSUED_AT = "issuedAt";

  /** 인증을 통과한 계정 ID가 담기는 요청 속성 키. 인자 리졸버가 이것만 읽는다. */
  public static final String AUTHENTICATED_ACCOUNT_ID = AdminSession.class.getName();

  private AdminSession() {}

  /**
   * 세션을 새로 발급한다. 딸려 온 세션이 있으면 먼저 버린다.
   *
   * <p>버리지 않고 속성만 덮으면 로그인 전에 심어 둔 식별자가 로그인 뒤에도 그대로 살아, 그 식별자를 아는 쪽이 남의 세션을 타고 들어온다.
   *
   * @return 방금 발급한 세션이 나르는 값. 만료 시각은 이것으로 계산한다 — 응답에 실을 값과 인터셉터가 거부할 시점이 같은 식에서 나와야 한다
   */
  public static AdminSessionState issue(
      HttpServletRequest request, String accountId, Instant issuedAt) {
    discard(request);
    HttpSession session = request.getSession(true);
    session.setAttribute(ACCOUNT_ID, accountId);
    session.setAttribute(ISSUED_AT, issuedAt);
    return new AdminSessionState(accountId, issuedAt);
  }

  /** 세션이 있으면 서버에서 없앤다. 없으면 아무 일도 하지 않는다 — 로그아웃의 멱등이 여기서 나온다. */
  public static void discard(HttpServletRequest request) {
    HttpSession session = request.getSession(false);
    if (session != null) {
      session.invalidate();
    }
  }

  /**
   * 세션이 나르는 값. 세션이 없거나 두 속성 중 하나라도 비면 비어 있다.
   *
   * @return 두 속성이 모두 제 타입으로 들어 있을 때만 값이 있다
   */
  public static Optional<AdminSessionState> read(HttpServletRequest request) {
    HttpSession session = request.getSession(false);
    if (session == null) {
      return Optional.empty();
    }
    if (session.getAttribute(ACCOUNT_ID) instanceof String accountId
        && !accountId.isEmpty()
        && session.getAttribute(ISSUED_AT) instanceof Instant issuedAt) {
      return Optional.of(new AdminSessionState(accountId, issuedAt));
    }
    return Optional.empty();
  }

  /** 검증을 통과한 계정 ID를 요청에 심는다. */
  public static void markAuthenticated(HttpServletRequest request, String accountId) {
    request.setAttribute(AUTHENTICATED_ACCOUNT_ID, accountId);
  }
}
