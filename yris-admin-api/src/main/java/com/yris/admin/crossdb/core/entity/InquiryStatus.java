package com.yris.admin.crossdb.core.entity;

import java.util.Arrays;
import java.util.List;
import java.util.Optional;

/**
 * 문의 처리 상태 — {@code received → in-progress → completed | no-reply-needed} 세 전이뿐이다.
 *
 * <p>상수 이름이 아니라 {@link #code()}가 저장·전송되는 값이다. 하이픈이 든 계약값이라 {@code @Enumerated}를 쓸 수 없고 매핑은 {@link
 * InquiryStatusConverter}가 진다({@link BlockType}과 같은 사정).
 *
 * <p>종결 두 값을 하나로 합치지 않는다 — 「답변 완료」와 「답변 불필요」는 같은 끝이지만 어드민이 나중에 목록에서 가려 보는 축이다.
 */
public enum InquiryStatus {
  RECEIVED("received"),
  IN_PROGRESS("in-progress"),
  COMPLETED("completed"),
  NO_REPLY_NEEDED("no-reply-needed");

  /** 더 이상 전이가 없는 상태 — 종결 스탬프를 요구하는 값이기도 하다. */
  private static final List<InquiryStatus> CLOSING = List.of(COMPLETED, NO_REPLY_NEEDED);

  private final String code;

  InquiryStatus(String code) {
    this.code = code;
  }

  public String code() {
    return code;
  }

  public boolean isClosing() {
    return CLOSING.contains(this);
  }

  /** 계약값을 열거로 되돌린다 — 어휘 밖이면 빈 값이다. 거절의 종류는 부르는 쪽이 정한다. */
  public static Optional<InquiryStatus> tryFrom(String code) {
    return Arrays.stream(values()).filter(status -> status.code.equals(code)).findFirst();
  }
}
