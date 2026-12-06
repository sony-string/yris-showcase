package com.yris.cowatch.tierlist.service;

import com.yris.cowatch.common.exception.YrisException;
import java.io.Serial;

/** 티어표 요청을 거부했음을 알린다. */
public class TierException extends YrisException {

  @Serial private static final long serialVersionUID = 1L;

  public TierException(TierErrorCode errorCode) {
    super(errorCode, null);
  }

  @Override
  public TierErrorCode errorCode() {
    return (TierErrorCode) super.errorCode();
  }
}
