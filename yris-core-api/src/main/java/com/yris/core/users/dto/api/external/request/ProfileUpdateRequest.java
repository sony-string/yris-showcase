package com.yris.core.users.dto.api.external.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;

/**
 * {@code PUT /v1/users/me/profile} 요청 본문 — 프로필 일괄 수정.
 *
 * <p>전체 교체이고 세 항목 모두 필수다. 없거나 {@code null}·빈 문자열이면 400이고 어떤 항목도 바뀌지 않는다. 닉네임은 표시 이름에 폴백이 없어서,
 * 성별·국가는 빈 값을 서버가 막아야 성별·국가가 빈 계정이 생기지 않아서다(ARCH-FDH-209 LD-7). 국가를 밝히지 않는 사용자는 비우는 대신 {@code ZZ}를
 * 보낸다.
 *
 * <p>허용 문자는 완성형 음절·영문 대소문자·숫자이고, 글자가 하나는 있어야 한다(숫자만은 불가). 낱자 자모·기호·전각을 막는 것은 판정(금칙어)이 아니라 <b>형식</b>
 * 판단이라 여기서 400으로 끊는다 — 화면 문구도 "쓸 수 없는 문자가 있어요"로 갈린다.
 *
 * <p>{@code birthDate}·{@code language}·{@code nicknameCode}가 없는 것이 계약이다 — 필드를 두고 무시하는 대신 아예 없앴다.
 *
 * <p>{@code gender}가 enum이 아니라 문자열인 것은 와이어 표현을 내부 enum과 결합하지 않기 위해서다 — 해석은 컨트롤러가 하고 대상 밖 값은 400이다.
 */
public record ProfileUpdateRequest(
    @NotBlank @Pattern(regexp = "^(?=.*[가-힣A-Za-z])[가-힣A-Za-z0-9]{1,20}$") String nickname,
    @NotBlank String gender,
    @NotBlank @Pattern(regexp = "[A-Za-z]{2}") String countryCode) {}
