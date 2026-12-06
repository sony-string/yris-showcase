package com.yris.admin.auth.dto.api.external.request;

import com.yris.admin.common.validation.MaxUtf8Bytes;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;

/**
 * 로그인 요청.
 *
 * <p>검증이 계정 조회보다 먼저 돌아야 400 응답이 아이디의 실존 여부를 나르지 않는다. 그래서 형식 검사는 전부 여기에서 끝낸다.
 *
 * @param id 로그인 ID. 트림 후 한 글자 이상이면 된다 — 길이 상한도 형식도 두지 않는다. 계정 ID의 모양은 시스템이 아니라 운영자가 정한다
 * @param password 입력 평문. 공백만으로 이루어진 값도 유효하다 — 트림하지 않으므로 앞뒤 공백이 곧 비밀번호의 일부다. 다만 비어 있을 수는 없고 UTF-8
 *     72바이트를 넘을 수도 없다 — bcrypt가 73바이트째부터 입력을 조용히 잘라내, 막지 않으면 앞 72바이트만 맞아도 로그인이 성립한다
 */
public record LoginRequest(@NotBlank String id, @NotEmpty @MaxUtf8Bytes(72) String password) {}
