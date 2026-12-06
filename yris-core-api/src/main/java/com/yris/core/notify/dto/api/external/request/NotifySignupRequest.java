package com.yris.core.notify.dto.api.external.request;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * 알림 신청 요청 본문.
 *
 * <p>{@code purpose} 필드가 <strong>없다</strong> — 서버가 {@code 'cowatch'}로 고정 주입하고, 클라이언트가 실어 보내도
 * Jackson이 미지 필드로 버린다(ARCH §6 LD-14). 요청 스키마에 두면 "무시한다"가 아니라 "받는다"가 계약이 된다.
 *
 * <p>검증은 이 웹 경계까지만이다({@code dto.md} — entity에 깔면 400이 500으로 샌다). 254는 RFC 5321 주소 상한.
 *
 * <p>검증 전에 앞뒤 공백만 접는다 — {@code @Email}은 패딩을 형식 위반으로 거부하는데, 계약(SPEC §4 케이스 11)은 {@code " User@… "}를
 * 유효 입력으로 받아 정규화 저장하라고 요구한다. 패딩은 입력 실수이지 형식 위반이 아니라는 판단이 그 케이스에 이미 박혀 있다. 컴팩트 생성자여야 하는 이유: record의
 * Bean Validation은 <strong>할당이 끝난 컴포넌트 값</strong>을 보므로, 여기서 접어야 검증이 접힌 값을 본다. 나머지
 * 정규화(NFC·lowercase)는 형식 판정과 무관하므로 서비스 소유로 남는다.
 */
public record NotifySignupRequest(@NotBlank @Email @Size(max = 254) String email) {

  public NotifySignupRequest {
    email = email == null ? null : email.trim();
  }
}
