package com.yris.core.policy.exception;

import com.yris.core.common.exception.ErrorCode;
import com.yris.core.common.exception.YrisException;
import java.io.Serial;

/**
 * 서빙할 정책 본문이 없다 — 404 {@code policy-not-found} (ARCH §5).
 *
 * <p>마스터에 슬러그가 없는 경우뿐 아니라 <b>발행된 버전이 없거나 그 버전의 해당 언어 본문이 없는</b> 경우도 여기로 모은다 — 클라이언트 입장에선 셋 다 "그 정책
 * 문서를 줄 수 없다"로 같고, 어느 쪽인지 알려 주면 미발행 정책의 존재만 흘린다.
 */
public class PolicyNotFoundException extends YrisException {

  @Serial private static final long serialVersionUID = 1L;

  public PolicyNotFoundException(String detail) {
    super(ErrorCode.POLICY_NOT_FOUND, detail);
  }
}
