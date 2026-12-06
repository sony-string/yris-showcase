package com.yris.cowatch.sync.repository;

/** 동기화 스크립트가 돌려주는 코드(SPEC §5.3). */
public enum SyncScriptCode {
  /** 받아들였다 — 방송한다. 원인이 함께 온다. */
  OK,
  /** 회차 바뀜 보고를 받아들였다 — 방송 뒤 회차 사건. */
  EPISODE,
  /** 종료 회차 완료 보고를 받아들였다 — 방송 뒤 완료 사건. */
  COMPLETED,
  /** 주기 보고를 저장만 했다(서버 하한) — 버전은 올렸고 방송하지 않는다. */
  STORED,
  /** 보고를 버렸다 — 사유가 함께 온다. 아무것도 쓰지 않았다. */
  DROPPED,
  /** 교체 사건이 바꿀 것이 없었다. */
  UNCHANGED,
  /** 침묵 처리가 할 일이 없었다(예약은 다시 잡았다). */
  SKIPPED,
  /** 침묵 원소가 없거나 점수가 바뀌었다 — 다른 서버가 처리했거나 보고가 미뤘다. */
  GONE,
  /** 동기화 상태가 없다. */
  NO_STATE,
  /** 방 상태가 Redis에 없다 — 방 찾기로 되살린 뒤 다시 한다. */
  RESTORE_NEEDED,
  /** 방 상태가 열린 방이 아니다. */
  ROOM_ENDED,
  /** 초기 상태를 만들었다. */
  CREATED,
  /** 상태가 이미 있어 초기화를 건너뛰었다. */
  EXISTS
}
