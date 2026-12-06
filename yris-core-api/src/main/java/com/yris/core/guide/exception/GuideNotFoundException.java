package com.yris.core.guide.exception;

import com.yris.core.common.exception.ErrorCode;
import com.yris.core.common.exception.YrisException;
import java.io.Serial;

/**
 * 가이드 404 — 여섯 사유의 <b>단일 응답 생성 지점</b>이다 (SPEC-FDH-7-serving §3.3).
 *
 * <p>detail을 사유별로 받지 않고 고정 문구 하나로 못 박는다: 상태코드·{@code type}·{@code title}·{@code detail}·헤더가 사유와
 * 무관하게 바이트 동일해야 마스킹이 성립한다(FR-11 · C-1). 사유는 던지는 쪽이 로그로만 남긴다({@link GuideNotFoundReason}).
 */
public class GuideNotFoundException extends YrisException {

  @Serial private static final long serialVersionUID = 1L;

  /** 사유와 무관한 고정 detail — 이 문구가 갈리면 마스킹이 깨진다(케이스 9가 대조한다). */
  static final String MASKED_DETAIL = "요청한 가이드를 찾을 수 없습니다.";

  public GuideNotFoundException() {
    super(ErrorCode.GUIDE_NOT_FOUND, MASKED_DETAIL);
  }
}
