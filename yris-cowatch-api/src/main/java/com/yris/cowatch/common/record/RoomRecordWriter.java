package com.yris.cowatch.common.record;

/**
 * 기록 종류 하나를 RDS에 반영한다 — 종류마다 스프링 빈 하나로 등록한다.
 *
 * <p>한 기록을 한 문장으로 반영하고, 같은 기록을 두 번 반영해도 결과가 같아야 한다(보류 목록 반영이 겹칠 수 있다). 방 행이 없어 버리는 판단도 작성기가 한다 — 버릴
 * 때는 로그를 남기고 정상으로 돌아간다. 예외를 던지면 재시도·보류 대상이다.
 *
 * @param <R> 이 작성기가 받는 기록
 */
public interface RoomRecordWriter<R extends RoomRecord> {

  /** 보류 목록 JSON의 {@code type} 값(예: {@code JOIN}). 작성기끼리 겹치지 않는다. */
  String type();

  /** 이 작성기가 받는 기록 클래스 — 보류 목록 JSON을 이 클래스로 되읽는다. */
  Class<R> recordType();

  /**
   * @param record 반영할 기록
   * @throws RuntimeException 쓰기 실패 — 재시도·보류 대상
   */
  void write(R record);
}
