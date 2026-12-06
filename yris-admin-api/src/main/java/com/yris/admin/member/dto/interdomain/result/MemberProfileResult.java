package com.yris.admin.member.dto.interdomain.result;

import java.time.Instant;
import java.util.UUID;

/**
 * 계정·닉네임 한 줄 — 같이보기 시계 봇 화면이 봇 계정을 보이는 데 쓴다(FDH-320).
 *
 * @param uid 회원 식별번호
 * @param nickname 닉네임 — 탈퇴했거나 프로필이 없으면 null
 * @param nicknameCode 6자리 0 채움 식별 코드 — 탈퇴했거나 프로필이 없으면 null
 * @param joinedAt 가입 시각
 * @param withdrawn 탈퇴 표시가 있는가
 */
public record MemberProfileResult(
    UUID uid, String nickname, String nicknameCode, Instant joinedAt, boolean withdrawn) {}
