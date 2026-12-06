package com.yris.cowatch.presence.service;

import com.yris.cowatch.common.room.RoomMember;
import java.util.List;
import java.util.UUID;

/**
 * {@code room.viewer-count} 본문 — 모양은 같이보기 공통 인터페이스 계약의 방 이벤트 절 그대로다.
 *
 * @param viewerCount 발행 시점의 접속 사용자 수
 * @param memberVersion 목록 버전 — 받는 쪽은 가진 값 + 1일 때만 적용한다
 * @param hostUserId 발행 시점의 방장
 * @param hostVersion 발행 시점의 방장 버전 — 방장 변경도 목록 버전을 올린다
 * @param joined 들어온 사람(닉네임을 못 풀면 두 닉네임 칸 null)
 * @param left 나간 사람 userId — 강퇴도 여기
 * @param closingAt 곧 끝남 — 확장으로 연결한 회원이 없어 빈 방 마감이 걸려 있으면 그 시각(봉투 {@code at}과 같은 형식), 아니면 null. 이 값만
 *     바뀌어도 목록 버전을 올려 낸다
 */
public record ViewerCountPayload(
    long viewerCount,
    long memberVersion,
    UUID hostUserId,
    long hostVersion,
    List<RoomMember> joined,
    List<UUID> left,
    String closingAt) {}
