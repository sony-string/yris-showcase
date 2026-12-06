package com.yris.core.progress.exception;

import com.yris.core.common.exception.ErrorCode;
import com.yris.core.common.exception.YrisException;
import java.io.Serial;

/**
 * (시즌, 회차)가 그 작품에 실존하지 않는다 — 422 {@code episode-not-found} (ARCH §5 · §6 D-5).
 *
 * <p>선언 경로에서만 던진다. 동기화 병합에서는 예외가 아니라 <b>그 항목만 건너뛰고 {@code skipped}로 노출</b>한다(SD-12) — 무효 항목 하나로 병합
 * 전체를 실패시키면 사용자가 로컬 이력을 통째로 잃는다. 최근 조회 내부 훅은 조회 성립 자체가 실존을 보장하므로 검증하지 않는다(ARCH §5).
 */
public class EpisodeNotFoundException extends YrisException {

  @Serial private static final long serialVersionUID = 1L;

  public EpisodeNotFoundException(String detail) {
    super(ErrorCode.EPISODE_NOT_FOUND, detail);
  }
}
