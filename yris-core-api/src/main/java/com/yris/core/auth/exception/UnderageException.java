package com.yris.core.auth.exception;

import com.yris.core.common.exception.ErrorCode;
import com.yris.core.common.exception.YrisException;
import java.io.Serial;

/**
 * 가입 생년월일이 만 14세 미만이다 — 422 {@code underage}.
 *
 * <p>가입 트랜잭션 <b>밖에서</b> 던져진다. 되돌릴 쓰기가 아예 없어야 "입력값을 어디에도 남기지 않는다"가 성립한다 — 트랜잭션 안에서 롤백에 기대면 실패한 가입의
 * 생년월일이 잠깐이라도 DB에 들어간다.
 *
 * <p>문구를 생성자로 받지 않고 상수로 박는다. 받은 생년월일을 detail에 끼워 넣는 경로를 아예 두지 않기 위해서다.
 */
public class UnderageException extends YrisException {

  @Serial private static final long serialVersionUID = 1L;

  private static final String DETAIL = "만 14세 미만은 가입할 수 없어요.";

  public UnderageException() {
    super(ErrorCode.UNDERAGE, DETAIL);
  }
}
