package com.yris.admin.common.exception;

import com.yris.admin.common.security.AdminSessionCookies;
import java.net.URI;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.springframework.context.MessageSourceResolvable;
import org.springframework.core.MethodParameter;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.ServletWebRequest;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

/**
 * 실패 응답이 만들어지는 단 한 곳.
 *
 * <p>{@code type}에 슬러그 문자열을 그대로 싣는다. RFC 9457은 URI를 요구하지만 상대 URI로 넣으면 문자열로 직렬화되고, 클라이언트가 분기 기준으로 쓰는
 * 값이 짧게 유지된다 — 계약 규약이 정한 의도된 이탈이다({@code yris-docs/context/backend/api.md}).
 *
 * <p>{@code @Order}가 필요한 이유는 ProblemDetail이 켜져 있으면 Boot도 같은 부모를 상속한 어드바이스를 하나 등록하기 때문이다. 순서를 박지 않으면
 * 어느 쪽이 먼저 잡을지가 등록 순서에 좌우되고, Boot 쪽이 이기면 슬러그 대신 {@code about:blank}가 나가 클라이언트 분기가 조용히 깨진다.
 */
@RestControllerAdvice
@Order(Ordered.HIGHEST_PRECEDENCE)
public class GlobalExceptionHandler extends ResponseEntityExceptionHandler {

  /**
   * 포스터 올리기 경로 넷 — 같이보기 작품의 목록용 커버·메인 배너, 메인 공지 배너 사진(FDH-391), 티어리스트 작품 포스터. 업로드 상한 초과를 이 경로에서만
   * {@code invalid-cover-file}로 바꾼다. 넷 다 화면이 같은 오류 갈래로 그린다.
   *
   * <p>경로 변수 모양은 보지 않는다 — 상한 초과는 핸들러를 고르기 전에 나므로 경로 문자열 말고는 판정할 재료가 없다.
   */
  private static final Pattern POSTER_UPLOAD_PATH =
      Pattern.compile(
          "^/v1/(cowatch-titles/[^/]+/(cover|banner)|main-banner-images|tier-list/items/[^/]+/poster)/?$");

  private final AdminSessionCookies adminSessionCookies;

  public GlobalExceptionHandler(AdminSessionCookies adminSessionCookies) {
    this.adminSessionCookies = adminSessionCookies;
  }

  @ExceptionHandler(YrisException.class)
  public ResponseEntity<ProblemDetail> handleYrisException(YrisException exception) {
    ErrorCode errorCode = exception.getErrorCode();
    ProblemDetail problemDetail =
        ProblemDetail.forStatusAndDetail(errorCode.getStatus(), exception.getMessage());
    problemDetail.setType(slugAsType(errorCode));
    exception.getProperties().forEach(problemDetail::setProperty);

    ResponseEntity.BodyBuilder response = ResponseEntity.status(errorCode.getStatus());
    if (errorCode.clearsSession()) {
      // 서버 세션만 없애면 브라우저가 죽은 식별자를 계속 실어 보낸다. 그 쿠키는 스크립트로 지울 수 없어
      // 응답에 삭제 쿠키를 싣는 것이 유일한 수단이다.
      response.header(HttpHeaders.SET_COOKIE, adminSessionCookies.expired().toString());
    }
    return response.body(problemDetail);
  }

  /**
   * Spring이 자체적으로 만드는 4xx의 {@code type}을 덮는다.
   *
   * <p>메서드 불일치·미디어 타입 불일치·본문 파싱 실패가 여기로 온다. 덮지 않으면 {@code about:blank}가 나가, 클라이언트는 카탈로그에 없는 값을 만나
   * 분기 기준을 세울 수 없다. 상태코드는 Spring이 고른 것을 그대로 둔다.
   */
  @Override
  protected ResponseEntity<Object> handleExceptionInternal(
      Exception exception,
      Object body,
      HttpHeaders headers,
      HttpStatusCode statusCode,
      WebRequest request) {
    ResponseEntity<Object> response =
        super.handleExceptionInternal(exception, body, headers, statusCode, request);
    if (response != null
        && response.getBody() instanceof ProblemDetail problemDetail
        && statusCode.is4xxClientError()) {
      problemDetail.setType(slugAsType(ErrorCode.INVALID_REQUEST));
    }
    return response;
  }

  /**
   * 업로드 상한 초과 — 포스터 경로(같이보기 커버·배너, 티어리스트 작품 포스터)만 400 {@code invalid-cover-file}로 바꾼다.
   *
   * <p>그 화면들은 「파일이 너무 크다」를 커버 파일 오류 한 갈래로 그린다(SD-25). 가이드 커버를 포함한 나머지 경로는 지금대로 413 {@code
   * invalid-request}다 — 바꾸면 그 화면의 분기가 조용히 달라진다.
   */
  @Override
  protected ResponseEntity<Object> handleMaxUploadSizeExceededException(
      MaxUploadSizeExceededException exception,
      HttpHeaders headers,
      HttpStatusCode status,
      WebRequest request) {
    if (request instanceof ServletWebRequest servletRequest
        && POSTER_UPLOAD_PATH.matcher(servletRequest.getRequest().getRequestURI()).matches()) {
      ResponseEntity<ProblemDetail> converted =
          handleYrisException(
              CoverImageException.invalidFile(
                  "cover file exceeds the upload limit (%d bytes)"
                      .formatted(exception.getMaxUploadSize())));
      return ResponseEntity.status(converted.getStatusCode()).body(converted.getBody());
    }
    return super.handleMaxUploadSizeExceededException(exception, headers, status, request);
  }

  /**
   * 경로·쿼리 파라미터 검증 실패의 {@code detail}에 <strong>어긋난 파라미터와 사유</strong>를 적는다.
   *
   * <p>Spring 기본 문구는 {@code "Validation failure"} 하나여서 <strong>무엇이 어긋났는지가 응답에 없다</strong>. 슬러그는 화면이
   * 문구를 고르는 기준일 뿐이고, 어느 파라미터가 왜 거절됐는지는 사람이 요청을 고치려고 읽는 값이라 응답에 있어야 한다.
   *
   * <p>상태코드와 {@code type}은 그대로 둔다 — 위 {@link #handleExceptionInternal}이 이미 카탈로그 슬러그로 덮었고, 여기서는 문구만
   * 채운다. 채울 것이 없으면 기본 문구를 그대로 남긴다(빈 {@code detail}이 «Validation failure»보다 나쁘다).
   */
  @Override
  protected ResponseEntity<Object> handleHandlerMethodValidationException(
      HandlerMethodValidationException exception,
      HttpHeaders headers,
      HttpStatusCode status,
      WebRequest request) {
    ResponseEntity<Object> response =
        super.handleHandlerMethodValidationException(exception, headers, status, request);
    String detail = describe(exception);
    if (response != null
        && response.getBody() instanceof ProblemDetail problemDetail
        && !detail.isBlank()) {
      problemDetail.setDetail(detail);
    }
    return response;
  }

  /** «파라미터 이름 + 제약 문구» 목록. 진단용 영문이고 화면에 그대로 그리는 문자열이 아니다. */
  private static String describe(HandlerMethodValidationException exception) {
    return exception.getParameterValidationResults().stream()
        .flatMap(
            result ->
                result.getResolvableErrors().stream()
                    .map(
                        error ->
                            "%s %s"
                                .formatted(nameOf(result.getMethodParameter()), messageOf(error))))
        .filter(described -> !described.isBlank())
        .collect(Collectors.joining(", "));
  }

  /** 제약이 남긴 문구. 없으면 «어긋났다»만 말한다 — 코드 목록을 그대로 흘리지 않는다. */
  private static String messageOf(MessageSourceResolvable error) {
    String message = error.getDefaultMessage();
    return message != null ? message : "is invalid";
  }

  /**
   * 파라미터 이름 — 없으면 자리 번호로 대신한다.
   *
   * <p>이름은 {@code -parameters} 컴파일 옵션이 있어야 살아남는다. 그 옵션이 빠진 빌드에서 «null must be a positive integer»가
   * 나가지 않도록 여기서 접는다.
   */
  private static String nameOf(MethodParameter parameter) {
    String name = parameter.getParameterName();
    return name != null ? name : "parameter " + parameter.getParameterIndex();
  }

  private URI slugAsType(ErrorCode errorCode) {
    return URI.create(errorCode.getSlug());
  }
}
