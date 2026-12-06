package com.yris.core.common.token;

import com.yris.core.common.AuthProvider;
import java.util.List;
import java.util.UUID;

/**
 * 티켓 클레임 (ARCH §6 D-2 확정 형태).
 *
 * <p>두 티켓은 <b>같은 형식</b>이다(SD-22) — 발급·검증 경로를 하나로 유지하는 편이 티켓 종류별 형식 분기보다 싸다는 판단이다. 그래서 한 record가 두
 * 용도를 모두 담고, 쓰지 않는 칸은 {@code null}이다. 어느 칸이 유효한지는 {@code purpose}가 정한다.
 *
 * <ul>
 *   <li>가입: {@code purpose=signup} + provider·providerUserId·프로필 3종·이메일 인증 여부
 *   <li>재동의: {@code purpose=reconsent} + uid·pendingPolicies — 사용자 식별자는 AT·RT와 같은 {@code
 *       users.uid}다(§6 D-10). JWE라 내부 id가 새는 것은 아니지만, 서버 밖으로 나가는 모든 토큰·티켓의 식별자를 uid 하나로 통일한다
 * </ul>
 *
 * <p>재동의 티켓의 {@code pendingPolicies}는 <b>믿지 않는다</b> — 제출 처리 시점에 재판정한다(ARCH §6 D-2). 티켓에 실리는 것은 FE
 * 표시용 힌트가 아니라 발급 시점의 스냅샷일 뿐이다.
 *
 * <p>이메일 인증 여부가 {@code Boolean}인 것은 재동의 티켓에 그 칸이 없어서다. 가입 티켓은 복호하면 항상 값이 있다 — 클레임이 없던 옛 티켓은 미인증으로
 * 채워진다({@link TicketProvider#decrypt}).
 */
public record TicketClaims(
    TicketPurpose purpose,
    UUID uid,
    AuthProvider provider,
    String providerUserId,
    String name,
    String email,
    Boolean emailVerified,
    String profileImageUrl,
    List<String> pendingPolicies) {

  /** 클레임 이름 — ARCH §6 D-2 표기 그대로 snake_case다. */
  static final String PURPOSE = "purpose";

  static final String PROVIDER = "provider";
  static final String PROVIDER_USER_ID = "provider_user_id";
  static final String NAME = "name";
  static final String EMAIL = "email";
  static final String EMAIL_VERIFIED = "email_verified";
  static final String PROFILE_IMAGE_URL = "profile_image_url";
  static final String PENDING_POLICIES = "pending_policies";

  public static TicketClaims signup(
      AuthProvider provider,
      String providerUserId,
      String name,
      String email,
      boolean emailVerified,
      String profileImageUrl) {
    return new TicketClaims(
        TicketPurpose.SIGNUP,
        null,
        provider,
        providerUserId,
        name,
        email,
        emailVerified,
        profileImageUrl,
        null);
  }

  public static TicketClaims reconsent(UUID uid, List<String> pendingPolicies) {
    return new TicketClaims(
        TicketPurpose.RECONSENT,
        uid,
        null,
        null,
        null,
        null,
        null,
        null,
        List.copyOf(pendingPolicies));
  }
}
