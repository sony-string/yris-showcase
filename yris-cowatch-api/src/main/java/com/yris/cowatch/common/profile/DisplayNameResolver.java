package com.yris.cowatch.common.profile;

import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * 사용자 닉네임 조회 — 방 도메인이 제공하는 계약이다. 클라이언트가 보낸 닉네임은 쓰지 않는다.
 *
 * <p>풀지 못한 사용자는 예외 대신 결과에서 뺀다 — 닉네임이 없다고 스냅샷·방송이 실패하지 않게. 호출이 막히는 시간은 사용자 100명마다 300ms를 넘지 않는다 — 채팅
 * 방송 스레드가 이 호출을 기다린다. 캐시와 장애 때의 이전 값 규칙은 구현({@link CoreDisplayNameResolver})이 정한다.
 */
public interface DisplayNameResolver {

  /**
   * 닉네임을 한 번에 조회한다.
   *
   * @param userIds 조회할 사용자
   * @return 없는 사용자와 풀지 못한 사용자는 결과에서 빠진다 — 호출자는 닉네임을 null로 낸다
   */
  Map<UUID, DisplayName> resolve(Set<UUID> userIds);

  /**
   * 그 방에서 쓰는 닉네임을 한 번에 조회한다 — 비회원은 방마다 다른 이름이라 그 방 이름({@link GuestRoomNames})을 먼저 보고, 없으면 비회원 명부의
   * 이름이다. 회원은 {@link #resolve(Set)}와 같다. 방 안에 이름을 내는 곳(스냅샷·시청자 변화분·방장 변경·채팅·입장 알림·최근 대화)은 이것을 부른다.
   *
   * @param roomId 이름을 내는 방
   * @param userIds 조회할 사용자
   * @return 없는 사용자와 풀지 못한 사용자는 결과에서 빠진다
   */
  Map<UUID, DisplayName> resolve(String roomId, Set<UUID> userIds);

  /**
   * 회원 닉네임만 조회한다 — 비회원(명부에 있는 번호)은 결과에서 뺀다. 방과 무관한 자리에서 비회원의 방 사이 공통 이름(토큰의 이름)을 내지 않으려는 곳이 부른다.
   *
   * @param userIds 조회할 사용자
   * @return 회원 중 풀린 사용자만 담긴다
   */
  Map<UUID, DisplayName> resolveMembers(Set<UUID> userIds);
}
