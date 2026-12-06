package com.yris.core.guiderequest.exception;

import com.yris.core.common.exception.ErrorCode;
import com.yris.core.common.exception.YrisException;
import java.io.Serial;

/**
 * 요청할 수 없는 작품 — 404 {@code anime-not-found}.
 *
 * <p>없는 작품과 공개 목록에 나오지 않는 작품을 같은 응답으로 낸다. 갈라 주면 공개 전 작품의 번호가 응답만으로 읽힌다.
 */
public class RequestableAnimeNotFoundException extends YrisException {

  @Serial private static final long serialVersionUID = 1L;

  public RequestableAnimeNotFoundException() {
    super(ErrorCode.ANIME_NOT_FOUND, "작품을 찾을 수 없습니다.");
  }
}
