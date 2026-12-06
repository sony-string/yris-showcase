package com.yris.cowatch.common.room;

import java.util.UUID;

/**
 * 스냅샷의 접속 중인 참여자 목록 항목.
 *
 * <p>목록은 접속 상태가 마지막으로 발행한 참여자 집합이다. {@code room.viewer-count}의 들어온 사람 항목도 같은 모양이다.
 *
 * @param userId 참여자
 * @param nickname 닉네임. 풀지 못하면 null
 * @param nicknameCode {@code #} 없는 숫자 6자리. 풀지 못하면 null
 * @param isHost 방장인지
 */
public record RoomMember(UUID userId, String nickname, String nicknameCode, boolean isHost) {}
