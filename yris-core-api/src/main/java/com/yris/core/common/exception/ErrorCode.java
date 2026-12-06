package com.yris.core.common.exception;

import lombok.Getter;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;

/**
 * 오류 코드 카탈로그 — ARCH-FDH-28 §5의 인증·읽음 이력 담당분.
 *
 * <p>슬러그가 그대로 RFC 9457 ProblemDetail의 {@code type} 값이 된다(URI 아님 — backend/api.md 확정). FE 분기는 이 값만
 * 본다.
 */
@Getter
@RequiredArgsConstructor
public enum ErrorCode {

  /** 요청 형식 위반(필수 필드 누락·값 형식 오류) — 전 엔드포인트 공통. */
  INVALID_REQUEST("invalid-request", HttpStatus.BAD_REQUEST),

  /** AT 없음·서명/만료 실패 — 인증 필요 엔드포인트 공통. */
  UNAUTHENTICATED("unauthenticated", HttpStatus.UNAUTHORIZED),

  /** 티켓 없음·복호화/서명/만료/purpose 실패 (ARCH §6 D-2). */
  ONBOARDING_TICKET_INVALID("onboarding-ticket-invalid", HttpStatus.UNAUTHORIZED),

  /** RT 블랙리스트 등재·재사용·탈퇴 계정 (auth.md · ARCH §6 D-1). */
  REFRESH_REJECTED("refresh-rejected", HttpStatus.UNAUTHORIZED),

  /** 세션 갱신 시점에 동의 버전 미달 (ARCH §6 D-2) — 응답에 pendingPolicies를 싣는다. */
  RECONSENT_REQUIRED("reconsent-required", HttpStatus.FORBIDDEN),

  /** 존재하지 않는 정책 슬러그 (ARCH §6 D-3). */
  POLICY_NOT_FOUND("policy-not-found", HttpStatus.NOT_FOUND),

  /** 작품 축에 없는 작품 (ARCH §6 D-5). */
  ANIME_NOT_FOUND("anime-not-found", HttpStatus.NOT_FOUND),

  /**
   * 폼 정의를 요청한 카테고리가 없거나 숨겨졌음.
   *
   * <p>두 사유가 한 코드인 것은 의도다 — 갈라 주면 숨긴 카테고리의 존재가 응답만으로 읽힌다.
   */
  INQUIRY_CATEGORY_NOT_FOUND("inquiry-category-not-found", HttpStatus.NOT_FOUND),

  /**
   * 레이트리밋 초과 — 응답에 {@code Retry-After}가 함께 실린다.
   *
   * <p>경로 규칙의 응답은 필터가 직접 쓴다(컨트롤러에 닿기 전에 끊기므로 예외 어드바이스를 지나지 않는다). 코드가 이름으로 세는 규칙은 {@link
   * RateLimitedException}으로 같은 모양을 낸다. 카탈로그에 두는 것은 슬러그의 원천을 한 곳에 두기 위해서다. 검증을 통과한 뒤에만 세야 하는 한도(이벤트
   * 댓글 30초 1개)는 서비스가 예외로 낸다.
   */
  RATE_LIMITED("rate-limited", HttpStatus.TOO_MANY_REQUESTS),

  /**
   * 새 비회원을 만들려는데 만 14세 이상 확인이 없음 — 비회원 쿠키가 없거나 무효인 요청이 본문 {@code ageConfirmed: true} 없이 왔다.
   *
   * <p>형식 위반과 같은 400이어도 코드를 가른다. 쿠키가 살아 있는지 모르는 클라이언트는 본문 없이 먼저 불러 보는데, 이 코드가 곧 「아직 비회원이 아니다」라는 답이다
   * — 화면은 이 코드를 보고 나이 확인을 받으러 가고, 형식 위반에는 그러지 않는다.
   */
  AGE_CONFIRMATION_REQUIRED("age-confirmation-required", HttpStatus.BAD_REQUEST),

  /** 가입 확정 시점에 같은 소셜 계정의 활성 계정 존재 (ARCH §6 D-1). */
  ALREADY_REGISTERED("already-registered", HttpStatus.CONFLICT),

  /** 필수 동의 누락 (FR-2) — 응답에 pendingPolicies를 싣는다. */
  CONSENT_INCOMPLETE("consent-incomplete", HttpStatus.UNPROCESSABLE_CONTENT),

  /**
   * 가입 생년월일이 만 14세 미만 (FR-3 · FR-4).
   *
   * <p>형식 위반의 400과 상태를 가르는 이유: 날짜 자체는 올바르고 <b>그 값으로는 계정을 만들 수 없다</b>는 의미 위반이다. 화면도 입력 오류가 아니라 가입
   * 불가를 안내한다.
   */
  UNDERAGE("underage", HttpStatus.UNPROCESSABLE_CONTENT),

  /**
   * 닉네임에 금칙어가 들었음 (FR-15).
   *
   * <p>어떤 낱말에 걸렸는지는 본문 어느 필드에도 싣지 않는다 — 알려 주면 그것이 곧 우회 표기를 찾는 탐침이 된다. 걸린 낱말은 서버 로그에만 남긴다.
   *
   * <p>허용 문자 밖 닉네임은 이 코드가 아니라 요청 검증의 400 {@code invalid-request}다. 상태를 가르는 이유는 화면 문구가 다르기 때문이다 ("쓸
   * 수 없는 문자가 있어요" 대 "다른 이름을 골라 주세요").
   */
  NICKNAME_REJECTED("nickname-rejected", HttpStatus.UNPROCESSABLE_CONTENT),

  /**
   * 닉네임을 바꾼 지 12시간이 안 됐음 — 응답에 {@code nextChangeAt}(다시 바꿀 수 있는 시각, ISO-8601 UTC)을 싣는다.
   *
   * <p>레이트리밋({@code rate-limited})과 상태는 같아도 코드를 가른다. 저쪽은 요청 빈도 한도라 잠시 뒤 다시 보내면 되고, 이쪽은 <b>정해진
   * 시각까지</b> 같은 변경이 막힌다 — 화면이 그 시각을 보여 줘야 한다.
   */
  NICKNAME_CHANGE_COOLDOWN("nickname-change-cooldown", HttpStatus.TOO_MANY_REQUESTS),

  /**
   * 닉네임 저장이 정해진 시간 안에 여러 번 거절됐음 — 응답에 {@code nextAttemptAt}(다시 시도할 수 있는 시각, ISO-8601 UTC)을 싣는다.
   *
   * <p>12시간 제한({@code nickname-change-cooldown})과 상태는 같아도 코드를 가른다. 저쪽은 바꾼 횟수, 이쪽은 <b>거절된 시도</b>의
   * 횟수라 화면 안내가 다르다. 시도 횟수 한도는 어드민이 바꾸는 값이다(ARCH-FDH-327 LD-5·LD-6).
   */
  NICKNAME_ATTEMPTS_EXCEEDED("nickname-attempts-exceeded", HttpStatus.TOO_MANY_REQUESTS),

  /**
   * 닉네임 판정을 받지 못했음 — AI 판정의 시간 초과·네트워크 오류·4xx/5xx·응답 형식 이상, 또는 거절 시도 횟수를 읽지 못함.
   *
   * <p>판정 없이 저장하지 않는다(실패 시 막기). 화면은 "잠시 후 다시 시도" 하나만 안내한다. 어떤 실패였는지는 서버 로그에만 남긴다.
   */
  NICKNAME_CHECK_UNAVAILABLE("nickname-check-unavailable", HttpStatus.SERVICE_UNAVAILABLE),

  /**
   * (시즌, 회차)가 그 작품에 실존하지 않음 (FR-9 · ARCH §6 D-5).
   *
   * <p>작품 부재(404)와 상태 코드를 가르는 이유: 작품은 있는데 회차만 어긋난 것은 "없는 리소스"가 아니라 <b>보낸 값이 그 작품의 회차 구성과 맞지
   * 않는다</b>는 의미 위반이다.
   */
  EPISODE_NOT_FOUND("episode-not-found", HttpStatus.UNPROCESSABLE_CONTENT),

  /**
   * 가이드 조회의 공통 404 마스킹 (SPEC-FDH-7-serving §3.3 · PRD FR-11).
   *
   * <p>여섯 사유(작품 부재 · anime/season/episode closed · 회차 축 부재 · 게시 이력 전무)가 <b>전부 이 하나</b>로 나간다 —
   * 존재/미게시 구분이 응답으로 새면 마스킹이 무의미하다(backend/api.md "마스킹은 전부 아니면 무의미"). 실제 사유는 서버 로그에만 남는다.
   */
  GUIDE_NOT_FOUND("guide-not-found", HttpStatus.NOT_FOUND),

  /**
   * 시스템 계정 첫 RT를 발급할 계정이 아님 (SPEC-FDH-336-core-be §3.2 · ARCH-FDH-336 §5 ②).
   *
   * <p>세 사유(행 없음 · 회원 계정 · 지운 시스템 계정)가 <b>전부 이 하나</b>로 나간다 — 내부 경로라도 갈라 주면 회원 uid의 존재가 응답만으로 읽힌다.
   * 실제 사유는 서버 로그에만 남는다.
   */
  SYSTEM_ACCOUNT_NOT_FOUND("system-account-not-found", HttpStatus.NOT_FOUND),

  /** 이벤트 댓글이 없거나 신고로 가려졌음 — 가린 댓글은 목록에서 빠지므로 지우기에서도 없는 댓글과 같게 낸다. */
  EVENT_COMMENT_NOT_FOUND("event-comment-not-found", HttpStatus.NOT_FOUND),

  /** 남의 댓글이나 비회원 댓글을 지우려 했음 — 회원은 자기 댓글만 지운다. 비회원 댓글은 본인 삭제가 없다. */
  EVENT_COMMENT_FORBIDDEN("event-comment-forbidden", HttpStatus.FORBIDDEN),

  /**
   * 이벤트 시장 지수를 줄 수 없음 — 원천(네이버 금융)을 읽지 못했고 24시간 안에 읽어 둔 값도 없다.
   *
   * <p>화면은 숫자 없이 고정 문구로 넘어간다. 어떤 실패였는지는 서버 로그에만 남긴다.
   */
  EVENT_MARKET_UNAVAILABLE("event-market-unavailable", HttpStatus.SERVICE_UNAVAILABLE);

  private final String slug;
  private final HttpStatus status;
}
