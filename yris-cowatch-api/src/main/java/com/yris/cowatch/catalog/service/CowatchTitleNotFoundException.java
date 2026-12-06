package com.yris.cowatch.catalog.service;

import com.yris.cowatch.common.exception.YrisException;
import java.io.Serial;

/** 공개이고 지우지 않은 같이보기 작품이 아니다 — 404 {@code cowatch-title-not-found}. */
public class CowatchTitleNotFoundException extends YrisException {

  @Serial private static final long serialVersionUID = 1L;

  /** 입력한 ID를 싣지 않는다 — 요청 경로에 이미 있고, 문구는 고정이어야 한다. */
  static final String DETAIL = "공개된 같이보기 작품이 아닙니다";

  public CowatchTitleNotFoundException() {
    super(CatalogErrorCode.COWATCH_TITLE_NOT_FOUND, DETAIL);
  }

  @Override
  public CatalogErrorCode errorCode() {
    return (CatalogErrorCode) super.errorCode();
  }
}
