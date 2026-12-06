package com.yris.cowatch.block.service;

import com.yris.cowatch.common.exception.YrisException;
import java.io.Serial;

/** 차단 요청을 거부했음을 알린다. */
public class BlockException extends YrisException {

  @Serial private static final long serialVersionUID = 1L;

  public BlockException(BlockErrorCode errorCode) {
    super(errorCode, null);
  }

  @Override
  public BlockErrorCode errorCode() {
    return (BlockErrorCode) super.errorCode();
  }
}
