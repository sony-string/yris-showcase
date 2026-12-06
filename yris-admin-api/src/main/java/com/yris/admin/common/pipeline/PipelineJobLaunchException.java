package com.yris.admin.common.pipeline;

import java.io.Serial;

/**
 * 잡이 접수되지 않았다 — 실행 기반 장애·거절·설정 누락 전부 여기로 접힌다.
 *
 * <p>접수 실패면 <strong>잡이 만들어지지 않았다</strong>. 그래서 이 실패는 부분 성공을 남기지 않고, 같은 발주를 사람이 다시 태우는 것으로 복구된다 — 자동
 * 재시도를 두지 않는 근거다.
 */
public class PipelineJobLaunchException extends RuntimeException {

  @Serial private static final long serialVersionUID = 1L;

  public PipelineJobLaunchException(String message, Throwable cause) {
    super(message, cause);
  }
}
