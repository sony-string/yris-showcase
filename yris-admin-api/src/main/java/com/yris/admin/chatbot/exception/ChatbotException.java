package com.yris.admin.chatbot.exception;

import com.yris.admin.common.exception.ErrorCode;
import com.yris.admin.common.exception.YrisException;
import java.io.Serial;

/**
 * 챗봇 기록 조회가 내는 실패 전부(SPEC-FDH-356-admin-api §3).
 *
 * <p>{@code detail}은 진단용 영문 한 줄이고 <strong>SQL·파라미터 값을 싣지 않는다</strong> — 어긴 파라미터 이름이나 예외 클래스 이름만 쓴다.
 * 사용자 식별번호가 파라미터로 오므로, 값을 넣는 순간 응답 본문과 예외 로그에 남는다.
 */
public class ChatbotException extends YrisException {

  @Serial private static final long serialVersionUID = 1L;

  private ChatbotException(ErrorCode errorCode, String detail) {
    super(errorCode, detail);
  }

  /** 조회 파라미터가 규칙을 어겼다. {@code field}는 처음 어긴 파라미터 이름이다. */
  public static ChatbotException invalidQuery(String field) {
    return new ChatbotException(ErrorCode.INVALID_QUERY, "%s is invalid".formatted(field));
  }

  /** 그 턴·대화가 없다. 식별자 형식이 틀린 경로도 여기다 — 그런 대상은 있을 수 없다. */
  public static ChatbotException notFound(String target) {
    return new ChatbotException(ErrorCode.NOT_FOUND, "%s not found".formatted(target));
  }

  /** 챗봇 DB 연결·시간 제한·SQL 실패 — 예외 클래스 이름만 싣는다. */
  public static ChatbotException unavailable(String exceptionClass) {
    return new ChatbotException(
        ErrorCode.CHATBOT_UNAVAILABLE, "chatbot database unavailable: " + exceptionClass);
  }
}
