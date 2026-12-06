package com.yris.admin.cowatch.exception;

/**
 * {@code coupang-play-input-rejected}의 확장 필드 {@code reason} — 어드민 확장·화면과 같은 어휘다(TVING {@link
 * TvingRejectReason}와 같은 꼴, cowatch-extension#66).
 *
 * <p>서버가 HTTP로 내는 것은 영화({@code MOVIE})와 직접 넣기의 {@code OTHER_TITLE}·{@code NO_ATTACHED_TITLE}뿐이다.
 * {@code NOT_FOUND}는 다시 수집 실패 보고의 {@code reason}으로 받는다. {@code NOT_EPISODE}는 확장과 화면만 쓴다.
 */
public enum CoupangPlayRejectReason {
  MOVIE,
  OTHER_TITLE,
  NO_ATTACHED_TITLE,
  NOT_FOUND,
  NOT_EPISODE
}
