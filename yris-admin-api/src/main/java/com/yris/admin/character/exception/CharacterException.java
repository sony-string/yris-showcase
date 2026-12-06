package com.yris.admin.character.exception;

import com.yris.admin.common.exception.ErrorCode;
import com.yris.admin.common.exception.YrisException;
import java.io.Serial;
import java.util.Map;

/**
 * 등장인물 탭의 결정 적재·취소가 거절하는 실패 전부.
 *
 * <p>코드마다 클래스를 두지 않는 근거는 형제 도메인과 같다 — 잡는 쪽이 {@code GlobalExceptionHandler} 하나뿐이라 타입으로 갈릴 이유가 없고,
 * 팩토리 메서드가 그 대신 <strong>어떤 거절이 있는지</strong>를 한 자리에 보여 준다.
 */
public class CharacterException extends YrisException {

  @Serial private static final long serialVersionUID = 1L;

  /** 대기 중 거절의 확장 속성 이름 — 같은 대상·같은 계열에 걸린 반영 대기 결정의 명령 번호다. */
  public static final String PENDING_COMMAND_ID = "pendingCommandId";

  private CharacterException(ErrorCode errorCode, String detail) {
    super(errorCode, detail);
  }

  private CharacterException(ErrorCode errorCode, String detail, Map<String, Object> properties) {
    super(errorCode, detail, properties);
  }

  /** 본문의 형태 위반 — 사유 공백·다른 작품의 엔티티·유형별 필수 값 누락·유형에 없는 필드, 계약의 형태 거절도 여기로 접힌다. */
  public static CharacterException invalidRequest(String detail) {
    return new CharacterException(ErrorCode.INVALID_REQUEST, detail);
  }

  /** 취소할 명령이 없다 — 번호가 없거나, 다른 작품 것이거나, 등장인물 결정이 아니다. */
  public static CharacterException notFound(String detail) {
    return new CharacterException(ErrorCode.NOT_FOUND, detail);
  }

  /**
   * 같은 대상·같은 계열의 반영 대기 결정이 이미 있다 — 다음 행동은 그 결정의 취소다.
   *
   * @param pendingCommandId 걸려 있는 결정의 명령 번호 — 계약이 거절 문면에 실은 값 그대로다
   */
  public static CharacterException decisionPending(String pendingCommandId) {
    return new CharacterException(
        ErrorCode.DECISION_PENDING, pendingCommandId, Map.of(PENDING_COMMAND_ID, pendingCommandId));
  }

  /** 계약이 지금 상태로는 할 수 없다고 거절했다(순환·가면↔본명·대표 아님 등) — 재시도가 영영 실패한다. */
  public static CharacterException contractRejected(String detail) {
    return new CharacterException(ErrorCode.CONTRACT_REJECTED, detail);
  }

  /** 취소하려는 결정이 이미 반영됐다 — 되돌리려면 반대 결정을 새로 내린다. */
  public static CharacterException commandConsumed(String detail) {
    return new CharacterException(ErrorCode.COMMAND_CONSUMED, detail);
  }

  /** 계약 호출이 장애로 실패했다 — 재시도가 복구다. */
  public static CharacterException upstreamUnavailable(String detail) {
    return new CharacterException(ErrorCode.UPSTREAM_UNAVAILABLE, detail);
  }
}
