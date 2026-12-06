package com.yris.cowatch.common.record;

/**
 * 방 기록의 입구 — 다른 도메인이 기록을 넘기는 한 자리다. 방 도메인이 구현한다.
 *
 * <p>제출은 바로 돌아간다. 전용 실행기가 작성기로 반영하고, 실패하면 재시도 뒤 Redis 보류 목록에 두었다가 주기 작업이 다시 반영한다.
 */
public interface RoomRecordSubmitter {

  /**
   * @param record 반영할 기록 — 그 클래스로 등록된 작성기가 있어야 한다
   * @throws IllegalArgumentException 그 클래스로 등록된 작성기가 없으면
   */
  void submit(RoomRecord record);
}
