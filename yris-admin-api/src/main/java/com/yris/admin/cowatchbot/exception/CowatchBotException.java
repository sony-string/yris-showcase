package com.yris.admin.cowatchbot.exception;

import com.yris.admin.common.exception.ErrorCode;
import com.yris.admin.common.exception.YrisException;
import java.io.Serial;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 같이보기 시계 봇이 내는 실패 전부(SPEC-FDH-307-admin-be §3.9).
 *
 * <p>{@code detail}은 진단용 영문이고 <strong>토큰·제목·닉네임 원문을 싣지 않는다</strong> — 어긴 칸 이름과 사유 이름만 쓴다. 이 문자열은 응답
 * 본문과 예외 로그로 그대로 나간다.
 *
 * <p>계정 오류(SPEC-FDH-336-admin-be §3.6)도 여기서 낸다. 확장 칸은 설정 검사 실패의 {@code field}·{@code reason}뿐이다.
 */
public class CowatchBotException extends YrisException {

  @Serial private static final long serialVersionUID = 1L;

  private CowatchBotException(ErrorCode errorCode, String detail, Map<String, Object> properties) {
    super(errorCode, detail, properties);
  }

  private static CowatchBotException of(ErrorCode errorCode, String detail) {
    return new CowatchBotException(errorCode, detail, Map.of());
  }

  /** 본문·경로 형식 위반. {@code field}는 처음 어긴 칸 경로다(값은 싣지 않는다). */
  public static CowatchBotException invalidRequest(String field) {
    return of(ErrorCode.INVALID_REQUEST, "%s is invalid".formatted(field));
  }

  public static CowatchBotException notFound() {
    return of(ErrorCode.COWATCH_BOT_NOT_FOUND, "cowatch bot not found");
  }

  public static CowatchBotException accountInUse() {
    return of(ErrorCode.COWATCH_BOT_ACCOUNT_IN_USE, "the account already has a bot");
  }

  public static CowatchBotException running() {
    return of(ErrorCode.COWATCH_BOT_RUNNING, "the bot is running");
  }

  /** 설정 검사 실패 — 처음 어긋난 칸 하나(SPEC §3.2). */
  public static CowatchBotException settingsInvalid(String field, String reason) {
    Map<String, Object> properties = new LinkedHashMap<>();
    properties.put("field", field);
    properties.put("reason", reason);
    return new CowatchBotException(
        ErrorCode.COWATCH_BOT_SETTINGS_INVALID,
        "%s is invalid: %s".formatted(field, reason),
        properties);
  }

  /** core 호출 실패, 또는 DB 읽기 실패. {@code reason}은 예외 클래스 이름·상태 코드만 쓴다. */
  public static CowatchBotException upstreamUnavailable(String reason) {
    return of(ErrorCode.UPSTREAM_UNAVAILABLE, "upstream unavailable: " + reason);
  }

  /** 봇 서버(감독)를 쓸 수 없다(SPEC §3.6). */
  public static CowatchBotException botServerUnavailable() {
    return of(ErrorCode.BOT_SERVER_UNAVAILABLE, "bot server unavailable");
  }

  /** 계정이 없거나 회원 계정이다. 계정 API 에서는 지운 계정도 여기다. */
  public static CowatchBotException accountNotFound() {
    return of(ErrorCode.COWATCH_BOT_ACCOUNT_NOT_FOUND, "bot account not found");
  }

  /** 지우기: 그 계정을 쓰는 봇이 돌고 있다. */
  public static CowatchBotException accountRunning() {
    return of(ErrorCode.COWATCH_BOT_ACCOUNT_RUNNING, "the account's bot is running");
  }

  /** 봇 추가·실행: 지운 시스템 계정이다. */
  public static CowatchBotException accountDeleted() {
    return of(ErrorCode.COWATCH_BOT_ACCOUNT_DELETED, "bot account was deleted");
  }
}
