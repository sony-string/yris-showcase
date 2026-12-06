package com.yris.admin.common.image;

import java.io.Serial;

/** 이미지 저장소 업로드 실패. 호출자가 이것을 도메인 오류로 접는다(커버는 {@code 502 cover-upload-failed}). */
public class ImageStoreException extends RuntimeException {

  @Serial private static final long serialVersionUID = 1L;

  public ImageStoreException(String message, Throwable cause) {
    super(message, cause);
  }
}
