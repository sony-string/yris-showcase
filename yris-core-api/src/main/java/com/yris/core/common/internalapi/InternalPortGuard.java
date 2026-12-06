package com.yris.core.common.internalapi;

import jakarta.servlet.DispatcherType;
import jakarta.servlet.ServletRequest;
import jakarta.servlet.ServletRequestWrapper;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpMethod;
import org.springframework.http.server.PathContainer;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.resource.NoResourceFoundException;
import org.springframework.web.util.UrlPathHelper;
import org.springframework.web.util.pattern.PathPattern;
import org.springframework.web.util.pattern.PathPatternParser;

/**
 * 내부 컨트롤러는 내부 포트로만, 내부 포트로는 내부 컨트롤러만 받는다 — 어긋나면 없는 경로와 같은 404다.
 *
 * <p>판정 재료는 <b>Spring이 고른 핸들러</b>와 <b>요청이 들어온 소켓 포트</b> 둘뿐이다. 경로 문자열로 가르면 공개 로드밸런서와 Spring의 경로 해석
 * 차이로 뚫린다 — {@code /v1/%69nternal/…}·{@code /v1;x/internal/…}는 접두어 검사를 비켜 가지만 Spring은 같은 내부 핸들러로
 * 매칭한다. 핸들러 기준이면 어떤 표기로 매칭됐든 막힌다. 포트는 요청 래퍼를 끝까지 벗긴 컨테이너 요청의 {@link ServletRequest#getLocalPort()},
 * 곧 연결이 실제로 들어온 소켓의 포트로만 읽는다 — 클라이언트 헤더로 바꿀 수 없는 값은 이것뿐이다. {@code getServerPort()}는 {@code Host}
 * 헤더를 따르고, 전달 헤더 처리를 켜면 감싼 요청의 {@code getLocalPort()}도 {@code Forwarded: by=<host>:<port>}의 포트를
 * 돌려준다. 둘 다 헤더 한 줄로 내부 포트인 척할 수 있다.
 *
 * <p>내부 여부는 핸들러 빈 타입의 패키지 이름에 {@code .controller.internal}이 들어 있는지로 가린다. 애너테이션 표시가 아니라 위치라서, 서비스 간
 * API를 이 구획 밖에 두면 가드가 보지 못하고 공개된다. 구획 안의 이름과 구획 밖의 내부 이름 금지는 ArchUnit 구조 룰이 맞춘다. 부분 문자열로 보는 것은 의도다
 * — {@code controller.internalapi} 같은 이웃 이름도 내부로 보아 공개 포트에서 막는다. 잘못 막힌 공개 API는 테스트에서 바로 드러나지만, 잘못
 * 열린 내부 API는 드러나지 않는다.
 *
 * <p>막을 때 응답을 직접 쓰지 않고 {@link NoResourceFoundException}을 던진다 — 공통 예외 처리기가 없는 경로의 404와 같은 본문을 만든다. 두
 * 경로 인자를 정적 리소스 처리기와 같은 방식으로 계산해야 가드가 없을 때 같은 요청이 받을 404와 본문이 같아져, 응답만으로 내부 경로의 존재를 알 수 없다.
 */
public class InternalPortGuard implements HandlerInterceptor {

  private static final String INTERNAL_CONTROLLER_PACKAGE = ".controller.internal";

  private static final PathPattern ANY_PATH = PathPatternParser.defaultInstance.parse("/**");

  private final int internalPort;

  public InternalPortGuard(int internalPort) {
    this.internalPort = internalPort;
  }

  @Override
  public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler)
      throws NoResourceFoundException {
    // 오류·비동기 재디스패치는 이미 한 번 판정을 지난 요청이다.
    if (request.getDispatcherType() != DispatcherType.REQUEST) {
      return true;
    }
    boolean internalHandler =
        handler instanceof HandlerMethod handlerMethod && isInternal(handlerMethod.getBeanType());
    boolean onInternalPort = socketPort(request) == internalPort;
    if (internalHandler != onInternalPort) {
      throw notFound(request);
    }
    return true;
  }

  private static boolean isInternal(Class<?> beanType) {
    return beanType.getPackageName().contains(INTERNAL_CONTROLLER_PACKAGE);
  }

  /** 필터가 감싼 요청을 끝까지 벗겨 연결이 들어온 소켓의 포트를 읽는다. */
  private static int socketPort(ServletRequest request) {
    ServletRequest current = request;
    while (current instanceof ServletRequestWrapper wrapper) {
      current = wrapper.getRequest();
    }
    return current.getLocalPort();
  }

  /**
   * 정적 리소스 처리기가 없는 경로에 던지는 것과 같은 모양의 예외.
   *
   * <p>리소스 경로는 원문 경로(디코딩 없음)에서 {@code /**} 패턴 안쪽을 떼어 중복 {@code /}를 합치고 앞뒤 {@code /}를 걷은 뒤, 조각별
   * {@code ;} 파라미터를 지운 값이다(예: {@code /v1//nope;a=b/} → {@code v1/nope}).
   */
  private static NoResourceFoundException notFound(HttpServletRequest request) {
    String requestPath = request.getRequestURI();
    String withinPattern =
        ANY_PATH.extractPathWithinPattern(PathContainer.parsePath(requestPath)).value();
    String resourcePath = UrlPathHelper.defaultInstance.removeSemicolonContent(withinPattern);
    return new NoResourceFoundException(
        HttpMethod.valueOf(request.getMethod()), requestPath, resourcePath);
  }
}
