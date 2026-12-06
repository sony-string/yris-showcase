package com.yris.cowatch.common.presence;

/** 방 스냅샷용 참여자 목록 — 마지막으로 발행한 집합과 그 버전을 한 번에 읽는다. 실시간 접속 서버가 구현한다. */
public interface MemberListReader {

  /**
   * @return 그 방의 발행 집합과 버전. 아직 발행이 없으면 빈 집합·0
   */
  MemberList members(String roomId);
}
