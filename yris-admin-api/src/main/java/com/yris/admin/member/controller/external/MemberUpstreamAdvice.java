package com.yris.admin.member.controller.external;

import com.yris.admin.common.exception.GlobalExceptionHandler;
import com.yris.admin.member.exception.MemberException;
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
 * 회원 관리 표면의 DB 실패 → 503 {@code upstream-unavailable}(SPEC §2 DB 실패 · {@code CowatchUpstreamAdvice}
 * 선례).
 *
 * <p>{@code yris_core}·{@code yris_admin}의 연결·조회·쓰기·커밋 실패를 모두 접는다. 열람 기록 실패(LD-8)와 변경 기록 실패(LD-6)도
 * 여기로 와서 «상세는 보이지 않고 변경은 저장되지 않았다»를 같은 슬러그로 알린다. 그대로 두면 500이라 어드민이 «서버 버그»와 «DB가 지금 없다»를 가리지 못한다.
 *
 * <p>{@code detail}에는 예외 클래스 이름만 쓴다 — 원 메시지에는 바인딩된 검색어·닉네임이 섞일 수 있다(LD-7). 전역 변환으로 넓히지 않고 이 컨트롤러에만
 * 건다.
 *
 * <p>{@code basePackageClasses}는 클래스가 아니라 <strong>그 패키지</strong>를 고른다 — 같은 패키지의 {@link
 * NicknameReviewController}(닉네임 검토)도 이 변환을 받는다. 그 표면도 같은 두 DB 를 같은 방식으로 쓰므로 의도한 범위다.
 */
@RestControllerAdvice(basePackageClasses = MemberController.class)
@Order(Ordered.HIGHEST_PRECEDENCE)
public class MemberUpstreamAdvice {

  private static final Logger LOG = LoggerFactory.getLogger(MemberUpstreamAdvice.class);

  private final GlobalExceptionHandler globalExceptionHandler;

  public MemberUpstreamAdvice(GlobalExceptionHandler globalExceptionHandler) {
    this.globalExceptionHandler = globalExceptionHandler;
  }

  @ExceptionHandler({
    DataAccessException.class,
    TransactionException.class,
    PersistenceException.class
  })
  public ResponseEntity<ProblemDetail> databaseUnavailable(RuntimeException exception) {
    // 원 메시지·스택은 남기지 않는다 — PostgreSQL 오류 문구가 바인딩 값(닉네임 등)을 담을 수 있다.
    LOG.warn("회원 관리 DB 실패 → 503. exception={}", exception.getClass().getName());
    return globalExceptionHandler.handleYrisException(
        MemberException.upstreamUnavailable(exception.getClass().getSimpleName()));
  }
}
