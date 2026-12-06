package com.yris.core.auth.service;

import com.yris.core.auth.dto.interdomain.command.SystemAccountRefreshTokenCommand;
import com.yris.core.auth.dto.interdomain.result.SystemAccountRefreshTokenResult;
import com.yris.core.auth.exception.SystemAccountNotFoundException;
import com.yris.core.common.token.RefreshTokenProvider;
import com.yris.core.common.token.RefreshTokenProvider.IssuedRefreshToken;
import com.yris.core.users.dto.interdomain.query.SystemAccountQuery;
import com.yris.core.users.dto.interdomain.result.SystemAccountResult;
import com.yris.core.users.service.UserService;
import java.time.temporal.ChronoUnit;
import java.util.Locale;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * 시스템 계정 첫 RT 발급 (ARCH-FDH-336 §5 ② · SD-15) — 어드민 서버가 봇을 「실행」할 때마다 부른다.
 *
 * <p>RT는 회원과 같은 키·수명·{@code jti} 규칙이다({@link RefreshTokenProvider#issue}). 서버에 보관하지 않고(SD-4), 다음부터는
 * 봇이 이 RT로 {@code /auth/refresh}를 부른다.
 *
 * <p>트랜잭션이 없다: 계정 판정은 {@code UserService}의 읽기 전용 트랜잭션이 소유하고, 발급은 그 밖에서 한다. DB 쓰기·Redis 접근이 없다.
 *
 * <p>거절은 세 사유 모두 같은 404이고 사유는 로그에만 남긴다. 로그에 토큰 값을 싣지 않는다 — 계정 식별자({@code uid})까지만 싣는다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SystemAccountTokenService {

  private final UserService userService;
  private final RefreshTokenProvider refreshTokenProvider;

  public SystemAccountRefreshTokenResult issue(SystemAccountRefreshTokenCommand command) {
    UUID uid = command.uid();
    SystemAccountResult account = userService.resolveSystemAccount(new SystemAccountQuery(uid));
    if (!account.isActive()) {
      log.info(
          "auth.system-account.refresh-token rejected uid={} reason={}",
          uid,
          account.verdict().name().toLowerCase(Locale.ROOT));
      throw new SystemAccountNotFoundException();
    }

    IssuedRefreshToken issued = refreshTokenProvider.issue(uid);
    log.info("auth.system-account.refresh-token issued uid={}", uid);
    // JWT exp는 초 단위로 직렬화된다 — 응답 시각을 같은 값으로 맞춘다.
    return new SystemAccountRefreshTokenResult(
        issued.token(), issued.expiresAt().truncatedTo(ChronoUnit.SECONDS));
  }
}
