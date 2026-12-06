package com.yris.cowatch.common.room;

import java.util.Optional;

/**
 * 방을 사람이 알아보게 적을 짧은 정보 — 같이보기 Slack 알림(FDH-300)이 알림마다 부르는 방 도메인 내부 조회다(계약 밖).
 *
 * <p>로비 요약 한 번만 읽는다. 방 상태를 복구하지 않고 닉네임·시청자 수도 모으지 않는다 — 메시지마다 부르기에 {@link RoomAccess#find}는 무겁다.
 */
public interface RoomBriefs {

  /**
   * @return 로비 요약이 없는 방(끝났거나 아직 요약이 복구되지 않은 방)은 빈 값
   */
  Optional<RoomBrief> find(String roomId);
}
