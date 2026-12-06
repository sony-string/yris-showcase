package com.yris.core.auth.controller.internal;

import com.yris.core.auth.dto.api.internal.response.SystemAccountRefreshTokenInternalResponse;
import com.yris.core.auth.dto.interdomain.command.SystemAccountRefreshTokenCommand;
import com.yris.core.auth.dto.interdomain.result.SystemAccountRefreshTokenResult;
import com.yris.core.auth.service.SystemAccountTokenService;
import com.yris.core.common.exception.InvalidRequestException;
import java.util.UUID;
import java.util.regex.Pattern;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 시스템 계정 첫 RT 발급 — 어드민 서버가 봇을 「실행」할 때 부른다(ARCH-FDH-336 §5 ② · SD-15).
 *
 * <p>인증 인자를 두지 않는다. 방어는 내부 포트 분리(이 패키지의 컨트롤러는 내부 포트로 들어온 요청만 받는다 — {@link
 * com.yris.core.common.internalapi.InternalPortGuard})와 보안그룹이 맡는다. 내주는 RT는 활성 시스템 계정의 것뿐이고 회원 uid는
 * 404다.
 *
 * <p>요청 본문·헤더는 읽지 않는다. 응답 헤더도 더하지 않는다({@code /auth/refresh}와 같다).
 *
 * <p>{@code uid}를 문자열로 받아 직접 검사한다. Spring의 {@code UUID} 변환에 맡기면 {@code UUID.fromString}이 비정규
 * 표기({@code 1-1-1-1-1})까지 받아들여 호출자의 버그가 400이 아니라 「없는 계정」으로 묻힌다. 식은 {@code
 * UserProfileInternalController}의 정식 표기 검사와 같다(16진 대소문자 무관). 형식 400이면 계정을 조회하지 않는다.
 */
@RestController
@RequiredArgsConstructor
public class SystemAccountTokenInternalController {

  private static final Pattern CANONICAL_UUID =
      Pattern.compile(
          "^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$");

  /** 거부한 값을 싣지 않는다 — 응답이 곧 로그·추적에 남는 자리라 입력을 되비추지 않는다. */
  private static final String INVALID_UID_DETAIL = "uid는 UUID 정식 표기여야 합니다.";

  private final SystemAccountTokenService systemAccountTokenService;

  @PostMapping("/v1/internal/system-accounts/{uid}/refresh-tokens")
  public SystemAccountRefreshTokenInternalResponse issueRefreshToken(@PathVariable String uid) {
    SystemAccountRefreshTokenResult result =
        systemAccountTokenService.issue(new SystemAccountRefreshTokenCommand(parseUid(uid)));
    return new SystemAccountRefreshTokenInternalResponse(result.refreshToken(), result.expiresAt());
  }

  private static UUID parseUid(String uid) {
    if (uid == null || !CANONICAL_UUID.matcher(uid).matches()) {
      throw new InvalidRequestException(INVALID_UID_DETAIL);
    }
    return UUID.fromString(uid);
  }
}
