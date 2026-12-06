package com.yris.cowatch.common.usage;

import java.util.UUID;

/**
 * 사건 하나의 기록 문맥 — 요청이나 연결이 실어 온 방문자 번호·기록 거부·출처와, 요청·연결의 토큰이 시스템 계정·비회원인지.
 *
 * <p>시스템 계정 표시는 기록 거부와 이용 사건 끄기에 관계없이 채운다 — 이용 사건 칸만이 아니라 Slack 알림 판정과 방 기록도 이 값을 쓴다.
 *
 * @param visitorId 방문자 번호. 거부면 항상 null, 받지 못했으면 null
 * @param optedOut 기록 거부 신호가 있었는지
 * @param client 출처 — {@code web}·{@code extension}, 판정하지 못하면 null
 * @param systemAccount 액세스 토큰이 시스템 계정(봇)의 것인지. 모르면 거짓
 * @param guest 액세스 토큰이 비회원의 것인지 — 이용 사건의 {@code logged_in}이 이 값의 반대다. 모르면 거짓
 */
public record UsageContext(
    UUID visitorId, boolean optedOut, String client, boolean systemAccount, boolean guest) {

  /** 받은 값이 하나도 없는 문맥 — 서버 안에서 만드는 명령과 시험용이다. */
  public static final UsageContext NONE = new UsageContext(null, false, null, false);

  public UsageContext {
    if (optedOut) {
      visitorId = null;
    }
  }

  /** 비회원이 아닌 토큰의 문맥. */
  public UsageContext(UUID visitorId, boolean optedOut, String client, boolean systemAccount) {
    this(visitorId, optedOut, client, systemAccount, false);
  }

  /**
   * @return 사건 줄의 {@code visitor_source} — 거부면 {@code opted_out}, 번호가 있으면 {@code header}, 둘 다 아니면
   *     null
   */
  public String visitorSource() {
    if (optedOut) {
      return "opted_out";
    }
    return visitorId == null ? null : "header";
  }

  /** 방문자 번호를 가린다 — 이 문맥을 품은 명령이 로그·예외 메시지에 실려도 번호가 나가지 않게. */
  @Override
  public String toString() {
    return "UsageContext[visitorId=%s, optedOut=%s, client=%s, systemAccount=%s, guest=%s]"
        .formatted(visitorId == null ? null : "***", optedOut, client, systemAccount, guest);
  }
}
