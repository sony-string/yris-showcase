package com.yris.admin.cowatch.controller.external;

import com.yris.admin.common.exception.GlobalExceptionHandler;
import com.yris.admin.cowatch.exception.CowatchException;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/**
 * 같이보기 표면의 DB 연결 실패 → 503 {@code upstream-unavailable}(§2 공통).
 *
 * <p>{@code yris_cowatch}·{@code yris_core} 풀은 lazy라 DB가 없어도 앱은 뜨고, 첫 사용에서 연결 예외가 난다 — 트랜잭션 시작에서는
 * {@code CannotCreateTransactionException}, 트랜잭션 밖 조회에서는 {@code
 * DataAccessResourceFailureException}이다. 그대로 두면 500이라 어드민이 「서버 버그」와 「DB가 지금 없다」를 가리지 못한다. 전역 변환으로
 * 넓히지 않고 같이보기 컨트롤러에만 건다.
 */
@RestControllerAdvice(basePackageClasses = CowatchTitleController.class)
@Order(Ordered.HIGHEST_PRECEDENCE)
public class CowatchUpstreamAdvice {

  private final GlobalExceptionHandler globalExceptionHandler;

  public CowatchUpstreamAdvice(GlobalExceptionHandler globalExceptionHandler) {
    this.globalExceptionHandler = globalExceptionHandler;
  }

  @ExceptionHandler({
    CannotCreateTransactionException.class,
    DataAccessResourceFailureException.class
  })
  public ResponseEntity<ProblemDetail> databaseUnavailable(RuntimeException exception) {
    return globalExceptionHandler.handleYrisException(
        CowatchException.upstreamUnavailable(
            "database unavailable: " + exception.getClass().getSimpleName()));
  }
}
