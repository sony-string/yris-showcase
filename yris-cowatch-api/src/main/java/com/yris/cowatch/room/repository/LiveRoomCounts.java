package com.yris.cowatch.room.repository;

/**
 * 열린 방 수를 봇이 연 방과 그 밖으로 나눈 값 — 둘의 합이 열린 방 전체다.
 *
 * @param botRooms 봇이 연 열린 방 수
 * @param memberRooms 그 밖(회원이 연) 열린 방 수
 */
public record LiveRoomCounts(long botRooms, long memberRooms) {}
