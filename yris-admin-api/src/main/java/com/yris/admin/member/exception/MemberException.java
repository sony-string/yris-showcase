package com.yris.admin.member.exception;

import com.yris.admin.common.exception.ErrorCode;
import com.yris.admin.common.exception.YrisException;
import java.io.Serial;

/**
 * 회원 관리가 내는 실패 전부(SPEC-FDH-294-admin-be §3.6).
 *
 * <p>{@code detail}은 진단용 영문이고 <strong>검색어·이메일·닉네임·사유 값을 싣지 않는다</strong> — 어긴 칸 이름만 쓴다. 이 문자열은 응답
 * 본문과 예외 로그로 그대로 나가므로, 값을 넣는 순간 검색어가 로그에 남는다(LD-7).
 */
public class MemberException extends YrisException {

  @Serial private static final long serialVersionUID = 1L;

  private MemberException(ErrorCode errorCode, String detail) {
    super(errorCode, detail);
  }

  /** 본문 칸이 규칙을 어겼다. {@code field}는 처음 어긴 칸 이름이다. */
  public static MemberException invalidRequest(String field) {
    return new MemberException(ErrorCode.INVALID_REQUEST, "%s is invalid".formatted(field));
  }

  /**
   * 조회 파라미터가 규칙을 어겼다(닉네임 검토 목록). {@code field}는 처음 어긴 파라미터 이름이다.
   *
   * <p>본문 위반({@link #invalidRequest})과 슬러그가 다른 것은 GET 목록들의 관례({@code InquiryQueryValidator}·{@code
   * GuideRequestService})를 따른 것이다 — 화면이 필터 칩과 입력 칸 오류를 다른 자리에 그린다.
   */
  public static MemberException invalidQuery(String field) {
    return new MemberException(ErrorCode.INVALID_QUERY, "%s is invalid".formatted(field));
  }

  /** 새 닉네임이 형식 규칙을 어겼다 — 값은 싣지 않는다. */
  public static MemberException nicknameInvalidFormat() {
    return new MemberException(
        ErrorCode.NICKNAME_INVALID_FORMAT, "nickname does not match the nickname format");
  }

  public static MemberException notFound() {
    return new MemberException(ErrorCode.MEMBER_NOT_FOUND, "member not found");
  }

  public static MemberException withdrawn() {
    return new MemberException(ErrorCode.MEMBER_WITHDRAWN, "member is withdrawn");
  }

  public static MemberException nicknameChanged() {
    return new MemberException(
        ErrorCode.MEMBER_NICKNAME_CHANGED, "nickname or nickname code differs from the expected");
  }

  /** 판정 행이 없거나 회원이 탈퇴했다 — 둘을 가르지 않는다. */
  public static MemberException nicknameReviewNotFound() {
    return new MemberException(ErrorCode.NICKNAME_REVIEW_NOT_FOUND, "nickname review not found");
  }

  /** 판정 행의 닉네임이 화면이 본 값과 다르다 — 두 닉네임 값은 싣지 않는다. */
  public static MemberException nicknameReviewStale() {
    return new MemberException(
        ErrorCode.NICKNAME_REVIEW_STALE, "judged nickname differs from the current review");
  }

  /** DB 연결·조회·쓰기·커밋 실패 — 예외 클래스 이름만 싣는다. */
  public static MemberException upstreamUnavailable(String exceptionClass) {
    return new MemberException(
        ErrorCode.UPSTREAM_UNAVAILABLE, "database unavailable: " + exceptionClass);
  }
}
