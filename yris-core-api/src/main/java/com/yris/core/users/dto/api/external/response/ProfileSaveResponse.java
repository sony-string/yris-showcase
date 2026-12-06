package com.yris.core.users.dto.api.external.response;

import java.time.LocalDate;

/**
 * {@code PUT /v1/users/me/profile} 200 응답 — 저장된 프로필 5종 (ARCH-FDH-209 §5 · LD-6).
 *
 * <p>조회 응답({@link ProfileDetailResponse})에서 {@code account}만 뺀 모양이다. 계정 정보는 이 저장이 바꾸지 못하므로 저장마다 다시
 * 읽지 않는다 — 화면은 진입 때 받은 값을 그대로 쓴다.
 *
 * <p>{@code nicknameCode}는 조회와 같은 0 채움 6자리 문자열이다. 변환이 빠지면 저장 직후 화면만 {@code #123}이 되고, 그 어긋남은 예외를 내지
 * 않는다.
 */
public record ProfileSaveResponse(
    LocalDate birthDate, String nickname, String nicknameCode, String gender, String countryCode) {}
