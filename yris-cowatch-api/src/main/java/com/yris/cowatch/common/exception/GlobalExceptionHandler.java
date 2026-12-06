package com.yris.cowatch.common.exception;

import java.net.URI;
import java.util.regex.Pattern;
import lombok.extern.slf4j.Slf4j;
import org.apache.tomcat.util.http.InvalidParameterException;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.validation.FieldError;
import org.springframework.web.ErrorResponse;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.exc.MismatchedInputException;

/**
 * REST 오류의 HTTP 상태·본문 매핑이 있는 유일한 자리({@code yris-docs/context/backend/conventions.md} 예외 처리).
 *
 * <p>형식은 RFC 9457 ProblemDetail(Spring 내장) 하나이고 {@code type}은 슬러그 문자열 그대로다. 도메인 예외는 {@link
 * YrisException} 하나로 받고, 프레임워크가 내는 요청 형식 오류(본문 파싱 실패·검증 실패 등)는 상속한 처리기가 받아 {@code type}만 카탈로그 값으로
 * 바꾸며, 나머지는 500으로 접는다. 세 경우가 한 클래스에 있어도 Spring이 예외 타입이 가장 가까운 처리기를 고르므로 캐치올이 앞의 둘을 가로채지 않는다.
 *
 * <p>모든 오류 응답에 {@code Cache-Control: no-store}를 싣는다 — 캐시를 허용하는 목록(로비)이 있어서, 그 경로의 400·5xx가
 * CDN·브라우저에 남으면 고친 요청도 한동안 같은 오류를 받는다. 필터로 미리 걸지 않고 응답을 만드는 이 세 자리에서 건다 — 예외가 들고 온 헤더와 겹쳐 두 줄이 되지
 * 않게 덮어쓴다.
 *
 * <p>순서를 값으로 박는 이유: {@code spring.mvc.problemdetails.enabled}를 켜면 Boot도 같은 부모를 상속한 advice를 등록한다. 둘이
 * 같은 프레임워크 예외를 맡으면 어느 쪽이 이기는지가 빈 등록 순서에 좌우되고, 지면 슬러그 대신 {@code about:blank}가 나간다.
 */
@Slf4j
@RestControllerAdvice
@Order(GlobalExceptionHandler.ORDER)
public class GlobalExceptionHandler extends ResponseEntityExceptionHandler {

  /** 맨 앞에서 한 칸 뒤 — 도메인이 자기 예외를 오류가 아닌 응답으로 바꿔야 할 때 그보다 앞에 설 자리를 남긴다. */
  public static final int ORDER = Ordered.HIGHEST_PRECEDENCE + 1;

  /** 본문 파싱 실패의 detail — 어느 칸인지 모를 때(문법이 깨진 본문 등). */
  static final String UNREADABLE_DETAIL = "요청 본문을 읽을 수 없습니다";

  /** 요청 파라미터 해석 실패의 detail — 어느 파라미터인지, 무슨 값이었는지는 싣지 않는다. */
  static final String UNPARSABLE_PARAMETERS_DETAIL = "요청 파라미터를 해석할 수 없습니다";

  /** detail에 싣는 칸 이름 — 요청 DTO의 속성 이름만 이 모양이다. 벗어나면 칸 이름 없이 고정 문구만 싣는다. */
  private static final Pattern FIELD_NAME = Pattern.compile("[A-Za-z][A-Za-z0-9_]{0,63}");

  /**
   * 도메인 예외 — 오류 종류의 상태·본문에 예외가 들고 온 확장 속성과 헤더를 싣는다.
   *
   * @param exception 도메인 예외
   */
  @ExceptionHandler(YrisException.class)
  public ResponseEntity<ProblemDetail> handleYrisException(YrisException exception) {
    return ResponseEntity.status(exception.errorCode().status())
        .headers(noStore(exception.responseHeaders()))
        .body(exception.toProblemDetail());
  }

  /**
   * 요청 검증 실패 — 어느 필드가 틀렸는지만 로그에 남긴다. 거부된 값은 남기지 않는다(입장 코드 같은 비밀이 실려 올 수 있다).
   *
   * @param exception 검증 실패
   */
  @Override
  protected ResponseEntity<Object> handleMethodArgumentNotValid(
      MethodArgumentNotValidException exception,
      HttpHeaders headers,
      HttpStatusCode status,
      WebRequest request) {
    log.warn(
        "request validation failed fields={}",
        exception.getBindingResult().getFieldErrors().stream().map(FieldError::getField).toList());
    return super.handleMethodArgumentNotValid(exception, headers, status, request);
  }

  /**
   * 프레임워크가 처리하는 요청 형식 오류의 {@code type}을 {@code invalid-request}로 덮는다.
   *
   * <p><b>400에만 건다.</b> 이 메서드는 경로 없음(404)·메서드 불일치(405)도 지나는데, 거기에 {@code invalid-request}를 실으면 상태와
   * 코드가 어긋난 응답을 클라이언트가 "보낸 값이 틀렸다"로 읽는다.
   */
  @Override
  protected ResponseEntity<Object> handleExceptionInternal(
      Exception exception,
      Object body,
      HttpHeaders headers,
      HttpStatusCode statusCode,
      WebRequest request) {
    ResponseEntity<Object> response =
        super.handleExceptionInternal(exception, body, noStore(headers), statusCode, request);
    if (response != null
        && response.getBody() instanceof ProblemDetail problemDetail
        && statusCode.value() == CommonErrorCode.INVALID_REQUEST.status().value()) {
      problemDetail.setType(URI.create(CommonErrorCode.INVALID_REQUEST.slug()));
    }
    return response;
  }

  /**
   * 요청 본문을 읽지 못함 — 문법이 깨졌거나 값의 JSON 타입이 칸과 다르다(공통 매퍼가 형 변환을 끈다). {@code detail}에는 고정 문구와 칸 이름만 싣고
   * 값은 싣지 않는다. 로그에도 예외 메시지를 남기지 않고 예외 종류와 칸 이름만 남긴다 — 파서 메시지에는 문제가 된 본문 조각이 그대로 실린다.
   *
   * @param exception 본문 파싱 실패
   */
  @Override
  protected ResponseEntity<Object> handleHttpMessageNotReadable(
      HttpMessageNotReadableException exception,
      HttpHeaders headers,
      HttpStatusCode status,
      WebRequest request) {
    String field = mismatchedField(exception.getMostSpecificCause());
    log.warn(
        "request body unreadable exception={} cause={} field={}",
        exception.getClass().getName(),
        exception.getMostSpecificCause().getClass().getName(),
        field);
    ProblemDetail body =
        CommonErrorCode.INVALID_REQUEST.toProblemDetail(
            field == null ? UNREADABLE_DETAIL : field + " 값의 타입이 올바르지 않습니다");
    return handleExceptionInternal(exception, body, headers, status, request);
  }

  /**
   * 요청 파라미터를 해석하지 못함 — 쿼리 문자열의 퍼센트 인코딩이 깨졌다({@code %zz} 등). 서블릿 컨테이너는 파라미터를 처음 읽을 때 해석하므로, 이 예외는
   * 컨트롤러 인자를 채우는 자리에서 나온다(낱개 파라미터든 레코드 바인딩이든 같다). 파라미터를 읽지 않는 경로는 같은 쿼리가 붙어도 지나간다.
   *
   * <p>보낸 쪽 잘못이라 400이다. 예외 메시지에는 파라미터 이름과 값이 그대로 들어 있어서 응답에도 로그에도 싣지 않는다 — 로그에는 예외 종류만 남긴다. 따로 잡지
   * 않으면 마지막 안전망이 500으로 접으면서 스택과 함께 그 메시지를 남긴다.
   *
   * @param exception 컨테이너가 던진 파라미터 해석 실패
   * @param request 현재 요청
   */
  @ExceptionHandler(InvalidParameterException.class)
  public ResponseEntity<Object> handleUnparsableParameters(
      InvalidParameterException exception, WebRequest request) {
    log.warn("request parameters unparsable exception={}", exception.getClass().getName());
    ProblemDetail body =
        CommonErrorCode.INVALID_REQUEST.toProblemDetail(UNPARSABLE_PARAMETERS_DETAIL);
    return handleExceptionInternal(
        exception, body, new HttpHeaders(), CommonErrorCode.INVALID_REQUEST.status(), request);
  }

  /**
   * 타입이 어긋난 칸의 경로(예: {@code episodeRange.startCowatchEpisodeId}) — 값 불일치가 아니거나 경로가 요청 DTO의 속성 이름
   * 모양이 아니면 null.
   */
  static String mismatchedField(Throwable cause) {
    if (!(cause instanceof MismatchedInputException mismatch)) {
      return null;
    }
    StringBuilder path = new StringBuilder();
    for (JacksonException.Reference reference : mismatch.getPath()) {
      String name = reference.getPropertyName();
      if (name != null) {
        if (!FIELD_NAME.matcher(name).matches()) {
          return null;
        }
        if (!path.isEmpty()) {
          path.append('.');
        }
        path.append(name);
      } else if (reference.getIndex() >= 0) {
        path.append('[').append(reference.getIndex()).append(']');
      }
    }
    return path.isEmpty() ? null : path.toString();
  }

  /**
   * 마지막 안전망 — 아무도 잡지 않은 예외를 500으로 접는다.
   *
   * <p>이게 없으면 처리 예외가 Spring 기본 오류 본문({@code timestamp·status·error})으로 나가 실패 응답 형식이 두 벌이 된다. {@code
   * detail}을 싣지 않는다 — 예외 메시지에는 내부 경로·쿼리가 실려 올 수 있고, 5xx 원인 조사는 응답이 아니라 서버 로그 몫이다.
   *
   * @param exception 처리되지 않은 예외
   */
  @ExceptionHandler(Exception.class)
  public ResponseEntity<ProblemDetail> handleUnhandled(Exception exception) {
    if (exception instanceof ErrorResponse errorResponse) {
      // 자기 상태·본문을 이미 들고 있는 MVC 예외 — 500으로 접으면 클라이언트 잘못이 서버 잘못으로 둔갑한다.
      return ResponseEntity.status(errorResponse.getStatusCode())
          .headers(noStore(errorResponse.getHeaders()))
          .body(errorResponse.getBody());
    }
    log.error("unhandled exception folded into 500", exception);
    return ResponseEntity.internalServerError()
        .headers(noStore(HttpHeaders.EMPTY))
        .body(ProblemDetail.forStatus(HttpStatus.INTERNAL_SERVER_ERROR));
  }

  /** 받은 헤더에 {@code Cache-Control: no-store}를 덮어쓴 사본 — 이미 있던 {@code Cache-Control}은 버린다. */
  private static HttpHeaders noStore(HttpHeaders headers) {
    HttpHeaders copy = new HttpHeaders();
    if (headers != null) {
      copy.putAll(headers);
    }
    copy.setCacheControl(CacheControl.noStore());
    return copy;
  }
}
