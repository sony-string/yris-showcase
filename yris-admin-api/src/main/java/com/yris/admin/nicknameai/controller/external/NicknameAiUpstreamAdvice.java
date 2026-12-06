package com.yris.admin.nicknameai.controller.external;

import com.yris.admin.common.exception.GlobalExceptionHandler;
import com.yris.admin.nicknameai.exception.NicknameAiException;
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
 * 판정 설정(기준값·거절 시도 한도) 변경의 기록 DB 실패 → 503 {@code upstream-unavailable}({@code MemberUpstreamAdvice}
 * 선례). 이 패키지의 두 컨트롤러에 함께 걸린다.
 *
 * <p>{@code yris_admin}의 연결·쓰기·커밋 실패를 접는다 — 기록이 안 되면 Redis 도 쓰지 않았다는 뜻이라 «저장되지 않았다»를 Redis 실패와 같은
 * 슬러그로 알린다. 둘은 {@code detail}의 머리({@code database unavailable}·{@code threshold store
 * unavailable}·{@code attempt limit store unavailable})로 갈린다. Redis 실패는 저장소가 이미 슬러그로 바꿔 던지므로 여기 오지
 * 않는다.
 *
 * <p>{@code detail}에는 예외 클래스 이름만 쓴다. 전역 변환으로 넓히지 않고 이 패키지에만 건다.
 */
@RestControllerAdvice(basePackageClasses = NicknameAiThresholdController.class)
@Order(Ordered.HIGHEST_PRECEDENCE)
public class NicknameAiUpstreamAdvice {

  private static final Logger LOG = LoggerFactory.getLogger(NicknameAiUpstreamAdvice.class);

  private final GlobalExceptionHandler globalExceptionHandler;

  public NicknameAiUpstreamAdvice(GlobalExceptionHandler globalExceptionHandler) {
    this.globalExceptionHandler = globalExceptionHandler;
  }

  @ExceptionHandler({
    DataAccessException.class,
    TransactionException.class,
    PersistenceException.class
  })
  public ResponseEntity<ProblemDetail> databaseUnavailable(RuntimeException exception) {
    LOG.warn("닉네임 AI 기준값 기록 DB 실패 → 503. exception={}", exception.getClass().getName());
    return globalExceptionHandler.handleYrisException(
        NicknameAiException.databaseUnavailable(exception.getClass().getSimpleName()));
  }
}
