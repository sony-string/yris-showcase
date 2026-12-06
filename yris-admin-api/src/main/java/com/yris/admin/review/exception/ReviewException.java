package com.yris.admin.review.exception;

import com.yris.admin.common.exception.ErrorCode;
import com.yris.admin.common.exception.YrisException;
import java.io.Serial;
import java.util.List;
import java.util.Map;

/**
 * 블록 검수 조회 4종·조작 4종이 거절하는 실패 전부.
 *
 * <p>코드마다 클래스를 두지 않는 근거는 형제 도메인과 같다 — 잡는 쪽이 {@code GlobalExceptionHandler} 하나뿐이라 타입으로 갈릴 이유가 없고,
 * 팩토리 메서드가 그 대신 <strong>어떤 거절이 있는지</strong>를 한 자리에 보여 준다.
 *
 * <p><strong>409 두 종은 기계 축을 확장 속성에 싣는다.</strong> 전이 충돌은 걸린 뷰·조건 목록({@code conflicts}), 대표 판 선택 충돌은
 * 사유 한 낱말({@code reason})이다. {@code detail}은 사람이 읽는 요약이라 화면이 그것을 파싱하지 않는다 — 문구를 가르는 재료는 슬러그와 확장
 * 속성뿐이다.
 */
public class ReviewException extends YrisException {

  @Serial private static final long serialVersionUID = 1L;

  /** 전이 충돌의 확장 속성 이름 — 화면이 이 이름으로 걸린 조건을 읽는다. */
  public static final String CONFLICTS_PROPERTY = "conflicts";

  /** 대표 판 선택 충돌의 확장 속성 이름. */
  public static final String REASON_PROPERTY = "reason";

  /** 항목 삭제 하한 거절의 확장 속성 이름. */
  public static final String NON_REMOVABLE_ITEM_PATHS_PROPERTY = "nonRemovableItemPaths";

  private ReviewException(ErrorCode errorCode, String detail) {
    super(errorCode, detail);
  }

  private ReviewException(ErrorCode errorCode, String detail, Map<String, Object> properties) {
    super(errorCode, detail, properties);
  }

  /** 본문·경로 값의 형식·어휘 위반 — 전이 목표, 명령 유형, 사유·지침 길이, 교정값 형태가 여기로 접힌다. */
  public static ReviewException invalidRequest(String detail) {
    return new ReviewException(ErrorCode.INVALID_REQUEST, detail);
  }

  /** 조회 파라미터·뷰 키 형식 위반 — 언어 생략, 경계 회차 형식, 콜론 4튜플 위반이 여기로 접힌다. */
  public static ReviewException invalidQuery(String detail) {
    return new ReviewException(ErrorCode.INVALID_QUERY, detail);
  }

  /**
   * 대상 뷰·판이 없다.
   *
   * <p>화면의 정상 경로에서는 목록에 실린 실존 행에서만 조작을 부르므로, 이 응답은 «목록이 낡았다»는 신호이기도 하다.
   */
  public static ReviewException notFound(String detail) {
    return new ReviewException(ErrorCode.NOT_FOUND, detail);
  }

  /**
   * 상태 전이 조건 미충족 — 사전 판정이 걸렸거나 계약이 전이를 거절했다.
   *
   * @param conflicts 걸린 뷰와 조건. 화면이 «원어가 먼저 검증돼야 한다»와 «게시본이 이미 나갔다»를 이 조건으로 가른다
   */
  public static ReviewException transitionConflict(String detail, List<Conflict> conflicts) {
    return new ReviewException(
        ErrorCode.TRANSITION_CONFLICT, detail, Map.of(CONFLICTS_PROPERTY, List.copyOf(conflicts)));
  }

  /** 검역이 걸려 있지 않은 뷰의 유지 확인 — 사전 판정과 계약 0행 양쪽이 같은 사실이다. */
  public static ReviewException noQuarantine(String detail) {
    return new ReviewException(ErrorCode.NO_QUARANTINE, detail);
  }

  /**
   * 대표 판을 바꿀 수 없다.
   *
   * @param reason {@code published}·{@code suppressed}·{@code already-active} 중 하나
   */
  public static ReviewException versionSelectConflict(String detail, String reason) {
    return new ReviewException(
        ErrorCode.VERSION_SELECT_CONFLICT, detail, Map.of(REASON_PROPERTY, reason));
  }

  /** 고칠·지울 원천 사실이나 그 항목이 지금 그 자리에 없다 — 화면은 사실 목록을 다시 받는다. */
  public static ReviewException factNotFound(String detail) {
    return new ReviewException(ErrorCode.FACT_NOT_FOUND, detail);
  }

  /** 같은 접기 키의 사실이 한 회차에 둘 이상이라 대상을 정할 수 없다. */
  public static ReviewException factAmbiguous(String detail) {
    return new ReviewException(ErrorCode.FACT_AMBIGUOUS, detail);
  }

  /** 읽기 전용 사실·규칙 밖 필드·고칠 수 없는 칸·허용 값 밖 값. */
  public static ReviewException fieldNotEditable(String detail) {
    return new ReviewException(ErrorCode.FIELD_NOT_EDITABLE, detail);
  }

  /**
   * 지우면 그 배열의 항목 수가 하한 아래로 내려간다.
   *
   * @param nonRemovableItemPaths 그 사실에서 지금 지울 수 없는 항목 경로 — 목록의 같은 칸과 같은 판정이라 화면이 그대로 덮어 그린다
   */
  public static ReviewException itemRemovalBelowBound(
      String detail, List<String> nonRemovableItemPaths) {
    return new ReviewException(
        ErrorCode.ITEM_REMOVAL_BELOW_BOUND,
        detail,
        Map.of(NON_REMOVABLE_ITEM_PATHS_PROPERTY, List.copyOf(nonRemovableItemPaths)));
  }

  /** 계약 표면 조회·호출이 장애로 실패했다 — 재시도가 복구다. */
  public static ReviewException contractUnavailable(String detail) {
    return new ReviewException(ErrorCode.CONTRACT_UNAVAILABLE, detail);
  }

  /**
   * 전이 충돌 한 건 — 어느 뷰가 어느 조건에 걸렸는가.
   *
   * @param viewKey 걸린 뷰의 콜론 4튜플
   * @param condition 걸린 조건 슬러그(상태·검역·격리·미소화 명령·원어 미승인·게시본 나감·게이트 미상)
   */
  public record Conflict(String viewKey, String condition) {}
}
