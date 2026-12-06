package com.yris.cowatch.common.profile;

import java.time.Instant;
import java.util.UUID;

/**
 * 비회원 접속 기록부 — 비회원의 입장·실시간 연결을 DB에 남기고 그 비회원의 마지막 이용 시각을 올린다.
 *
 * <p>운영 로그는 보관 기간이 짧아 처리방침의 접속 기록 보관 기간을 지키지 못한다. 그래서 같은 순간을 DB에도 남긴다. 구현은 비회원 도메인이 한다 — 공통 패키지는
 * 도메인을 참조하지 않으므로 계약만 여기 둔다.
 */
public interface GuestAccessLedger {

  /**
   * 접속 한 번을 남긴다 — 같은 접속(비회원·종류·방·IP)이 짧은 시간 안에 되풀이되면 처음 한 번만 남긴다. 실패는 예외로 알린다 — 입장·연결을 막지 않는 것은 부르는
   * 쪽({@link GuestArrivals})의 몫이다.
   *
   * @param access 남길 접속
   */
  void record(GuestAccess access);

  /**
   * 비회원 접속 한 번.
   *
   * @param guestId 비회원 번호
   * @param kind 입장(REST)인지 실시간 연결인지
   * @param roomId 입장한 방 — 연결이면 null
   * @param clientIp 접속 IP. 모르면 null
   * @param userAgent User-Agent(256자까지). 없으면 null
   * @param at 접속 시각
   */
  record GuestAccess(
      UUID guestId, Kind kind, String roomId, String clientIp, String userAgent, Instant at) {

    /** 접속 종류 — DB에는 {@code name()}으로 들어간다. */
    public enum Kind {
      JOIN,
      CONNECT
    }
  }
}
