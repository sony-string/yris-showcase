package com.yris.core.auth.service;

import com.yris.core.auth.dto.interdomain.command.GuestSessionCommand;
import com.yris.core.auth.dto.interdomain.result.GuestSessionResult;
import com.yris.core.auth.exception.AgeConfirmationRequiredException;
import com.yris.core.common.ratelimit.NamedRateLimiter;
import com.yris.core.common.token.AccessTokenProvider;
import com.yris.core.common.token.GuestClaims;
import com.yris.core.common.token.GuestTokenProvider;
import com.yris.core.users.dto.interdomain.command.IssueGuestIdentityCommand;
import com.yris.core.users.dto.interdomain.result.GuestIdentityResult;
import com.yris.core.users.service.UserProfileService;
import java.util.Optional;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * 비회원 토큰 발급 — 쿠키가 살아 있으면 같은 비회원으로 다시 내주고, 없으면 나이 확인을 받고 새로 만든다.
 *
 * <p>회원 세션({@link AuthService})과 섞지 않는다. 회원 RT를 읽지 않고 회원 쿠키를 건드리지도 않는다 — 로그인한 사람이 로그아웃하면 이 쿠키 덕에 같은
 * 비회원으로 돌아간다. 비회원은 DB 행이 없어 트랜잭션도 없다.
 *
 * <p>발급 제한은 경로가 아니라 판정 뒤에 센다. 새로 만들기와 다시 받기가 같은 경로라 경로 규칙으로는 둘을 가를 수 없고, 쿠키 유무를 묻는 첫 호출(나이 확인 없는
 * 400)까지 만들기로 세면 공유 IP의 첫 방문자들이 한도를 먹는다.
 *
 * <p>성공한 발급마다 운영 기록을 한 줄 남긴다 — 비회원 번호·접속 IP·User-Agent·새로 만들었는지. 비회원은 DB에 흔적이 없어 문제가 된 비회원을 거슬러 찾을
 * 원천이 이 기록뿐이다. 그 밖의 개인정보는 싣지 않는다. 값은 메시지 글이 아니라 키-값 필드로 싣는다 — User-Agent는 보내는 쪽이 고르는 글이라 메시지에 이어
 * 붙이면 다른 필드처럼 보이는 글을 끼워 넣을 수 있다.
 */
@Slf4j
@Service
public class GuestSessionService {

  /** 새 비회원 만들기 한도 — 설정 {@code yris.rate-limit.rules}의 경로 없는 규칙 이름이다. */
  static final String CREATE_RULE = "guest-create";

  /** 같은 비회원으로 다시 받기 한도. */
  static final String REISSUE_RULE = "guest-reissue";

  /** 운영 기록에 싣는 User-Agent 길이 상한. */
  static final int USER_AGENT_MAX = 256;

  private final UserProfileService userProfileService;
  private final AccessTokenProvider accessTokenProvider;
  private final GuestTokenProvider guestTokenProvider;
  private final NamedRateLimiter rateLimiter;

  /** 두 한도가 설정에 없으면 기동을 멈춘다 — 빠진 채로 뜨면 비회원 발급이 한도 없이 열린다. */
  public GuestSessionService(
      UserProfileService userProfileService,
      AccessTokenProvider accessTokenProvider,
      GuestTokenProvider guestTokenProvider,
      NamedRateLimiter rateLimiter) {
    rateLimiter.requireRules(CREATE_RULE, REISSUE_RULE);
    this.userProfileService = userProfileService;
    this.accessTokenProvider = accessTokenProvider;
    this.guestTokenProvider = guestTokenProvider;
    this.rateLimiter = rateLimiter;
  }

  public GuestSessionResult issue(GuestSessionCommand command) {
    Optional<GuestClaims> current = guestTokenProvider.verify(command.guestToken());
    GuestClaims guest = current.isPresent() ? reissue(current.get(), command) : create(command);

    log.atInfo()
        .setMessage("auth.guest.session")
        .addKeyValue("created", current.isEmpty())
        .addKeyValue("guestId", guest.uid())
        .addKeyValue("clientIp", command.client().ip())
        .addKeyValue("userAgent", truncate(command.client().userAgent()))
        .log();
    return new GuestSessionResult(
        accessTokenProvider.issueGuest(guest), guestTokenProvider.issue(guest));
  }

  private static String truncate(String userAgent) {
    return userAgent == null || userAgent.length() <= USER_AGENT_MAX
        ? userAgent
        : userAgent.substring(0, USER_AGENT_MAX);
  }

  private GuestClaims reissue(GuestClaims current, GuestSessionCommand command) {
    rateLimiter.consume(REISSUE_RULE, command.client().ip());
    return current;
  }

  /** 나이 확인이 한도보다 먼저다 — 확인 없는 요청은 만들지 않을 요청이라 한도를 쓰지 않는다. */
  private GuestClaims create(GuestSessionCommand command) {
    if (!command.ageConfirmed()) {
      throw new AgeConfirmationRequiredException();
    }
    rateLimiter.consume(CREATE_RULE, command.client().ip());
    GuestIdentityResult identity =
        userProfileService.issueGuestIdentity(
            new IssueGuestIdentityCommand(command.nicknameLanguage()));
    return new GuestClaims(identity.uid(), identity.nickname(), identity.nicknameCode());
  }
}
