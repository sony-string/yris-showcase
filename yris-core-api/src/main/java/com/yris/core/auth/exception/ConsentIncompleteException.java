package com.yris.core.auth.exception;

import com.yris.core.common.exception.ErrorCode;
import com.yris.core.common.exception.YrisException;
import java.io.Serial;
import java.util.List;
import java.util.Map;

/**
 * 가입 확정 시점에 필수 동의가 미달이다 — 422 {@code consent-incomplete} (FR-2 · ARCH §5).
 *
 * <p>가입 트랜잭션 안에서 던져진다 — 계정이 만들어지지 않도록 롤백을 태우는 것이 이 예외의 두 번째 역할이다(케이스 8·9의 "계정 미생성").
 *
 * <p>재동의의 미달({@link ReconsentRequiredException} 403)과 상태 코드가 다른 이유: 가입은 아직 계정이 없어 "권한 부족"이 아니라 "제출
 * 내용이 요건을 못 채웠다"이고, FE도 재동의 모달이 아니라 가입 동의 모달을 다시 그린다.
 */
public class ConsentIncompleteException extends YrisException {

  @Serial private static final long serialVersionUID = 1L;

  private final transient List<PendingPolicy> pendingPolicies;

  public ConsentIncompleteException(List<PendingPolicy> pendingPolicies) {
    super(ErrorCode.CONSENT_INCOMPLETE, "필수 정책 동의가 완료되지 않았습니다.");
    this.pendingPolicies = List.copyOf(pendingPolicies);
  }

  @Override
  public Map<String, Object> extensions() {
    return Map.of("pendingPolicies", pendingPolicies);
  }
}
