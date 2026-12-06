package com.yris.admin.cowatchbot.controller.external;

import com.yris.admin.common.exception.GlobalExceptionHandler;
import com.yris.admin.cowatchbot.exception.CowatchBotException;
import jakarta.persistence.PersistenceException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.dao.DataAccessException;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.TransactionException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/**
 * 봇 관리 컨트롤러 한정 DB 실패 → 503 {@code upstream-unavailable}(SPEC-FDH-307-admin-be §3.9 · {@code
 * MemberUpstreamAdvice} 선례). 조회·설정 검사 중 회원·작품 읽기 실패, 봇 추가·실행의 계정 읽기 실패가 여기로 온다.
 *
 * <p>{@code basePackageClasses}가 이 패키지라 같은 패키지의 봇 계정 컨트롤러(SPEC-FDH-336-admin-be §3.6)에도 걸린다 — 시스템
 * 계정 읽기·쓰기 실패(UNIQUE 위반·NUL 거절 포함)가 같은 503 이다.
 *
 * <p>그대로 두면 500 이라 어드민이 «서버 버그»와 «DB 가 지금 없다»를 가리지 못한다. {@code detail}에는 예외 클래스 이름만 싣는다.
 */
@RestControllerAdvice(basePackageClasses = CowatchBotController.class)
@Order(Ordered.HIGHEST_PRECEDENCE)
public class CowatchBotUpstreamAdvice {

  private static final Logger LOG = LoggerFactory.getLogger(CowatchBotUpstreamAdvice.class);

  private final GlobalExceptionHandler globalExceptionHandler;

  public CowatchBotUpstreamAdvice(GlobalExceptionHandler globalExceptionHandler) {
    this.globalExceptionHandler = globalExceptionHandler;
  }

  @ExceptionHandler({
    DataAccessException.class,
    TransactionException.class,
    PersistenceException.class
  })
  public ResponseEntity<ProblemDetail> databaseUnavailable(RuntimeException exception) {
    LOG.warn("봇 관리 DB 실패 → 503. exception={}", exception.getClass().getName());
    return globalExceptionHandler.handleYrisException(
        CowatchBotException.upstreamUnavailable(exception.getClass().getSimpleName()));
  }
}
