package com.yris.admin.cowatch.service;

/** 같이보기 Slack 알림 종류 — 스위치 칸 하나씩이다(SPEC-FDH-300 §1). */
public enum SlackNotifyKind {
  /** 채팅 메시지마다. */
  CHAT,
  /** 방 생성·종료. */
  ROOM,
  /** 방 참여. */
  JOIN
}
