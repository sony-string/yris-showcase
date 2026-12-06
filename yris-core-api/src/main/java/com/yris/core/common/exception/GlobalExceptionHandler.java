package com.yris.core.common.exception;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

/**
 * HTTP 상태·오류 바디 매핑의 유일한 위치 (backend/conventions.md 예외 처리).
 *
 * <p>형식은 RFC 9457 ProblemDetail(Spring 내장) 하나이고, {@code type}은 카탈로그 슬러그 문자열 그대로다 — URI가 아니라 상대 URI로
 * 실어 문자열로 직렬화되게 한다(backend/api.md 확정, 의도된 이탈).
 *
 * <p><b>{@code @Order}가 붙은 이유</b>: {@code spring.mvc.problemdetails.enabled=true}면 Boot도 {@code
 * ResponseEntityExceptionHandler}를 상속한 어드바이스를 하나 등록한다. 둘 다 같은 Spring 예외(본문 파싱 실패·Bean Validation
 * 등)를 맡을 수 있어, 순서를 명시하지 않으면 어느 쪽이 이기는지가 빈 등록 순서에 좌우된다 — 그때 카탈로그 슬러그({@code invalid-request}) 대신 기본값
 * {@code about:blank}가 나가고 FE 분기가 조용히 깨진다. 우선순위를 값으로 박아 그 경합을 없앤다.
 */
@RestControllerAdvice
@Order(GlobalExceptionHandler.ORDER)
public class GlobalExceptionHandler extends ResponseEntityExceptionHandler {

  /**
   * 맨 앞에서 한 칸 뒤.
   *
   * <p>Boot 가 등록하는 어드바이스보다는 앞이어야 하고(아래 설명), 도메인이 자기 예외를 오류가 아닌 응답으로 바꾸려면 그보다 앞에 설 자리가 하나 있어야 한다 — 맨
   * 앞을 이 클래스가 차지하면 그 자리를 두고 순서가 같아져, 어느 쪽이 이기는지가 다시 빈 등록 순서에 좌우된다.
   */
  public static final int ORDER = Ordered.HIGHEST_PRECEDENCE + 1;

  /**
   * 코드가 세는 레이트리밋 초과 — 필터의 429와 같은 본문 문자열을 그대로 낸다.
   *
   * <p>{@link ProblemDetail}로 돌려주면 스프링이 비어 있는 {@code instance}에 요청 경로를 채워 필터 응답과 모양이 갈린다. 그래서 본문을
   * 글로 쓴다.
   */
  @ExceptionHandler(RateLimitedException.class)
  public ResponseEntity<String> handleRateLimited(RateLimitedException exception) {
    return ResponseEntity.status(exception.getErrorCode().getStatus())
        .headers(exception.responseHeaders())
        .contentType(new MediaType(MediaType.APPLICATION_PROBLEM_JSON, StandardCharsets.UTF_8))
        .body(RateLimitedException.PROBLEM_BODY);
  }

  @ExceptionHandler(YrisException.class)
  public ResponseEntity<ProblemDetail> handleYrisException(YrisException exception) {
    ProblemDetail problemDetail =
        ProblemDetail.forStatusAndDetail(
            exception.getErrorCode().getStatus(), exception.getMessage());
    problemDetail.setType(slugAsType(exception.getErrorCode()));
    exception.extensions().forEach(problemDetail::setProperty);
    return ResponseEntity.status(exception.getErrorCode().getStatus())
        .headers(exception.responseHeaders())
        .body(problemDetail);
  }

  /**
   * Spring이 자체 처리하는 요청 형식 오류(파라미터 누락·타입 불일치·본문 파싱 실패 등)의 {@code type}을 카탈로그 값으로 덮는다.
   *
   * <p>Spring 기본값은 {@code about:blank}라 FE 분기 기준(슬러그)이 서지 않는다.
   *
   * <p><b>400 에만 건다.</b> 이 메서드는 경로 없음(404)·메서드 불일치(405)·미디어 타입(415)도 함께 지나는데, 거기에 {@code
   * invalid-request}를 실으면 카탈로그가 400 이라고 선언한 코드가 404 응답 본문에 담긴다 — 상태와 코드가 어긋난 응답을 FE 가 「보낸 값이 틀렸다」로
   * 읽는다. 그 밖의 4xx 는 카탈로그에 자리가 없으므로 기본값으로 두고, FE 는 모르는 {@code type} 을 공통 일시 오류로 떨어뜨린다.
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
        && statusCode.value() == ErrorCode.INVALID_REQUEST.getStatus().value()) {
      problemDetail.setType(slugAsType(ErrorCode.INVALID_REQUEST));
    }
    return response;
  }

  private URI slugAsType(ErrorCode errorCode) {
    return URI.create(errorCode.getSlug());
  }
}
