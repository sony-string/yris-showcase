package com.yris.cowatch.presence.service;

import java.util.UUID;

/**
 * 만료된 방장 유예.
 *
 * @param roomId 방
 * @param absentHostId 부재 방장
 * @param expectedHostVersion 유예를 건 때의 방장 버전 — 방장 교체의 기대 버전
 * @param resolveTo 보류 해소 대상(보류 중 들어온 첫 사람). 없으면 null
 */
public record GraceExpiry(
    String roomId, UUID absentHostId, long expectedHostVersion, UUID resolveTo) {}
