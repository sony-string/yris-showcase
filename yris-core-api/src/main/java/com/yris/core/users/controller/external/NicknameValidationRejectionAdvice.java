package com.yris.core.users.controller.external;

import com.yris.core.common.exception.GlobalExceptionHandler;
import com.yris.core.common.security.AccessTokenAuthenticationFilter;
import com.yris.core.users.service.NicknameAttemptLimit;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.FieldError;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.WebRequest;

/**
 * 프로필 저장의 닉네임 칸 400을 거절 시도로 센다 — 판정 1단계(문자 검사)의 거절도 거절 시도 한도에 든다(ARCH-FDH-327 §5 · SD-6 ·
 * SPEC-FDH-327-api §3.2).
 *
 * <p><b>왜 여기서 세나</b>: 문자 검사는 요청 DTO의 {@code @Valid}라 서비스에 닿기 전에 끝난다. 서비스는 그 거절을 볼 수 없다.
 *
 * <p><b>세는 것</b>: 필드 오류 중 {@code nickname}이 있는 400 — 칸이 없거나 {@code null}·빈 값, 허용 문자 밖, 길이 초과. <b>세지
 * 않는 것</b>: 성별·국가 칸만 틀린 400, 깨진 JSON, 컨트롤러의 성별 값 400, 인증된 회원이 없는 요청, 닉네임 판정 스위치가 꺼진 때. 세기에 실패해도 400
 * 그대로다.
 *
 * <p><b>응답은 전역 처리기가 만든다</b>: 같은 예외를 {@link GlobalExceptionHandler}에 넘겨 그 응답을 그대로 돌려준다 — 이 처리기가 있든
 * 없든 본문(키·{@code type}·{@code detail})이 한 글자도 다르지 않다. 전역 처리기보다 앞에 서야 이 예외를 먼저 집으므로 맨 앞 순서를 단다(선례
 * {@code HoneypotResponseAdvice}). 프로필 저장 컨트롤러에만 건다.
 *
 * <p>한도 부품을 {@link ObjectProvider}로 받는 것은 웹 슬라이스 테스트 때문이다 — 슬라이스는 대상 컨트롤러와 상관없이 어드바이스를 모두 올리는데, 다른
 * 컨트롤러의 슬라이스에는 서비스 빈이 없다. 실제 실행에서는 언제나 있다.
 */
// 전역 어드바이스가 먼저 서 있다 — 그쪽이 이 예외를 먼저 집으면 세지 못한다.
@Order(Ordered.HIGHEST_PRECEDENCE)
@RestControllerAdvice(assignableTypes = UserProfileController.class)
public class NicknameValidationRejectionAdvice {

  /** 닉네임 칸의 이름 — 저장 요청 DTO의 필드 이름이다. */
  static final String NICKNAME_FIELD = "nickname";

  private final ObjectProvider<NicknameAttemptLimit> attemptLimit;
  private final GlobalExceptionHandler globalExceptionHandler;

  public NicknameValidationRejectionAdvice(
      ObjectProvider<NicknameAttemptLimit> attemptLimit,
      GlobalExceptionHandler globalExceptionHandler) {
    this.attemptLimit = attemptLimit;
    this.globalExceptionHandler = globalExceptionHandler;
  }

  @ExceptionHandler(MethodArgumentNotValidException.class)
  public ResponseEntity<Object> countNicknameRejection(
      MethodArgumentNotValidException exception, WebRequest request) throws Exception {
    if (nicknameRejected(exception)
        && request.getAttribute(
                AccessTokenAuthenticationFilter.AUTHENTICATED_USER_ID,
                RequestAttributes.SCOPE_REQUEST)
            instanceof Long userId) {
      NicknameAttemptLimit limit = attemptLimit.getIfAvailable();
      if (limit != null && limit.enabled()) {
        limit.countRejection(userId);
      }
    }
    return globalExceptionHandler.handleException(exception, request);
  }

  private static boolean nicknameRejected(MethodArgumentNotValidException exception) {
    return exception.getBindingResult().getFieldErrors().stream()
        .map(FieldError::getField)
        .anyMatch(NICKNAME_FIELD::equals);
  }
}
