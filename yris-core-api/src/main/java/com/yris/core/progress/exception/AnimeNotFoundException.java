package com.yris.core.progress.exception;

import com.yris.core.common.exception.ErrorCode;
import com.yris.core.common.exception.YrisException;
import java.io.Serial;

/**
 * 작품 축에 없는 작품이다 — 404 {@code anime-not-found} (ARCH §5 · §6 D-5).
 *
 * <p>쓰기 지점 한 곳에서 막아 소비 화면(FDH-26·27)의 계약을 "실존 값만 온다"로 유지한다. 대가는 작품 온보딩이 늦으면 정당한 선언도 거부된다는 것이고, 그건
 * 운영 순서(작품 등록이 가이드 게시보다 선행)로 흡수한다(ARCH §7).
 */
public class AnimeNotFoundException extends YrisException {

  @Serial private static final long serialVersionUID = 1L;

  public AnimeNotFoundException(String detail) {
    super(ErrorCode.ANIME_NOT_FOUND, detail);
  }
}
