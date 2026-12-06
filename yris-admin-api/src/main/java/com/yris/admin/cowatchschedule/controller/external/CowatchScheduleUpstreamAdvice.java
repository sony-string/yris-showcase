package com.yris.admin.cowatchschedule.controller.external;

import com.yris.admin.common.exception.GlobalExceptionHandler;
import com.yris.admin.cowatchschedule.exception.CowatchScheduleException;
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
 * 편성표 컨트롤러 한정 DB 실패 → 503 {@code upstream-unavailable}({@code CowatchBotUpstreamAdvice} 꼴).
 *
 * <p>{@code yris_cowatch}(편성·작품·회차)와 {@code yris_core}(편성한 회원 닉네임) 읽기·쓰기 실패 <strong>전부</strong>를
 * 잡는다 — GRANT 가 없을 때의 권한 거부도 여기로 와야 503 이다. 넣기에서 표 제약이 막은 것(겹침·CHECK·외래키)은 서비스가 먼저 슬러그로 번역해 여기 오지
 * 않는다. 그대로 두면 500 이다. {@code detail}에는 예외 클래스 이름만 싣는다.
 */
@RestControllerAdvice(basePackageClasses = CowatchScheduleController.class)
@Order(Ordered.HIGHEST_PRECEDENCE)
public class CowatchScheduleUpstreamAdvice {

  private static final Logger LOG = LoggerFactory.getLogger(CowatchScheduleUpstreamAdvice.class);

  private final GlobalExceptionHandler globalExceptionHandler;

  public CowatchScheduleUpstreamAdvice(GlobalExceptionHandler globalExceptionHandler) {
    this.globalExceptionHandler = globalExceptionHandler;
  }

  @ExceptionHandler({
    DataAccessException.class,
    TransactionException.class,
    PersistenceException.class
  })
  public ResponseEntity<ProblemDetail> databaseUnavailable(RuntimeException exception) {
    LOG.warn("편성표 DB 실패 → 503. exception={}", exception.getClass().getName());
    return globalExceptionHandler.handleYrisException(
        CowatchScheduleException.upstreamUnavailable(exception.getClass().getSimpleName()));
  }
}
