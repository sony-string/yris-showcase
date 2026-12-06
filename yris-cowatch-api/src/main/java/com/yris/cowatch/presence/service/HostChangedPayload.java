package com.yris.cowatch.presence.service;

import com.yris.cowatch.common.profile.DisplayName;

/**
 * {@code room.host-changed} 본문 — 모양은 같이보기 공통 인터페이스 계약의 방 이벤트 절 그대로다.
 *
 * @param host 새 방장 — 닉네임을 못 풀면 두 닉네임 칸이 null이고 userId는 늘 싣는다
 * @param reason 교체 사유({@code GRACE_EXPIRED} 하나)
 * @param hostVersion 바뀐 뒤 방장 버전 — 같은 버전으로 두 번 나가지 않는다
 */
public record HostChangedPayload(DisplayName host, String reason, long hostVersion) {}
