package com.yris.core.auth.dto.api.external.request;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import java.time.LocalDate;
import java.util.List;

/**
 * {@code POST /auth/signup} · {@code POST /auth/reconsent} 요청 본문 (SPEC §3).
 *
 * <p>두 엔드포인트가 같은 타입을 쓰되 {@code profile}의 취급이 갈린다: <b>가입은 필수</b>(FR-18 — 없으면 400)이고 <b>재동의는 담지
 * 않는다</b>(개정분 동의만 — ARCH §5). 그래서 {@code profile}에 {@code @NotNull}을 걸지 않고, 가입 경로가 부재를 400으로 끊는다 —
 * 애너테이션으로 걸면 프로필을 보낼 이유가 없는 재동의까지 막힌다.
 *
 * <p>표시 언어({@code lang}) 필드는 <b>없다</b>(2026-07-25 개정) — 동의 이력에 언어를 기록하지 않기 때문이다(ARCH §4 ⑦).
 *
 * <p>여기 있는 것은 <b>형식 검증</b>뿐이고 위반은 400 {@code invalid-request}다. "제출한 동의가 최신 필수 정책 전부를 덮는가"는 형식이 아니라
 * 의미라 서비스가 판정하고 422·403으로 답한다 — 이것이 SPEC §3의 400/422 구분 기준이다.
 */
public record ConsentSubmissionRequest(
    @NotEmpty @Valid List<ConsentItem> consents, @Valid ProfileSubmission profile) {

  /** 제출 항목 하나 — {@code version}이 원시 int가 아닌 것은 누락(null)을 400으로 잡기 위해서다. */
  public record ConsentItem(@NotBlank String policySlug, @NotNull Integer version) {}

  /**
   * 가입 시 함께 받는 프로필 — <b>생년월일 하나</b>다.
   *
   * <p>닉네임·성별·국가·표시 언어를 뺀 것은 가입이 그 값을 받지 않기 때문이다: 이름은 서버가 발급하고, 성별·국가는 가입 트랜잭션이 채우며, 세 항목의 사용자 입력은
   * 퍼널 2/2가 프로필 저장 계약으로 보낸다.
   *
   * <p>뺀 필드가 실려 와도 400이 아니라 <b>무시</b>다(Jackson 기본 동작). 서버 축소가 화면 개편보다 먼저 나가는 창에서 옛 동의 모달이 그 값들을 계속
   * 보내기 때문이다 — 그 창에서 400을 내면 가입 자체가 막힌다.
   */
  public record ProfileSubmission(@NotNull LocalDate birthDate) {}
}
