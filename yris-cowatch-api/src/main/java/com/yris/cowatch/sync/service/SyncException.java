package com.yris.cowatch.sync.service;

import com.yris.cowatch.common.exception.YrisException;
import java.io.Serial;

/** 동기화 조회를 처리하지 못했음을 알린다(조회 REST의 503). */
public class SyncException extends YrisException {

  @Serial private static final long serialVersionUID = 1L;

  public SyncException(SyncErrorCode errorCode) {
    super(errorCode, null);
  }

  @Override
  public SyncErrorCode errorCode() {
    return (SyncErrorCode) super.errorCode();
  }
}
