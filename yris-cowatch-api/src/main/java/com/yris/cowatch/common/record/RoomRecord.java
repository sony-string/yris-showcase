package com.yris.cowatch.common.record;

/**
 * 방 기록 한 건 — 참여·강퇴·방장 위임처럼 응답을 RDS 쓰기에 묶지 않고 비동기로 반영하는 기록의 표지다.
 *
 * <p>구현은 record로 둔다. 기록 종류({@code type})는 이 레코드 클래스로 등록된 {@link RoomRecordWriter}가 정하고, 보류 목록에는 종류를
 * 붙인 JSON으로 들어갔다가 같은 작성기의 레코드 클래스로 되읽힌다.
 */
public interface RoomRecord {}
