package com.yris.admin.cowatch.exception;

/**
 * {@code netflix-input-rejected}의 확장 필드 {@code reason}(SPEC §3.6) — 어드민 확장·화면과 같은 어휘다.
 *
 * <p>앞 넷은 작품 입력, 뒤 둘은 링크 입력(소속 확인), 마지막은 요청 전 판정이다. {@code NOT_FOUND}는 두 입력 모두에 쓴다. 서버가 직접 내는 것은
 * {@code OTHER_TITLE}·{@code NO_ATTACHED_TITLE}뿐이고, 앞 넷은 다시 수집 실패 보고(#23)의 {@code reason}으로 받는다.
 * {@code NOT_EPISODE}는 확장과 화면만 쓴다.
 */
public enum NetflixRejectReason {
  NOT_FOUND,
  NOT_TITLE,
  MOVIE,
  NOT_AVAILABLE,
  OTHER_TITLE,
  NOT_EPISODE,
  NO_ATTACHED_TITLE
}
