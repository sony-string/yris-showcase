package com.yris.cowatch.chat.service;

import com.yris.cowatch.common.exception.YrisException;
import java.io.Serial;

/** 채팅 요청을 거부하거나 처리하지 못했음을 알린다. */
public class ChatException extends YrisException {

  @Serial private static final long serialVersionUID = 1L;

  public ChatException(ChatErrorCode errorCode) {
    super(errorCode, null);
  }

  @Override
  public ChatErrorCode errorCode() {
    return (ChatErrorCode) super.errorCode();
  }
}
