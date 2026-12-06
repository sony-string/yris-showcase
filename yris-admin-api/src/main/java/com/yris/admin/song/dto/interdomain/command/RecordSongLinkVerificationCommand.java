package com.yris.admin.song.dto.interdomain.command;

import java.util.UUID;

/**
 * 수동 재확인 기록 — 사람이 링크 원본의 존재를 눈으로 확인한 사실을 남긴다(FR-12).
 *
 * <p>재설정 일수는 여기 없다 — 링크의 플랫폼으로 서버가 정한다(SPEC-FDH-141-api §2).
 *
 * @param actorName 확인자. 세션에서 온다 — 요청 본문에 행위자 필드를 두지 않는다
 */
public record RecordSongLinkVerificationCommand(long animeId, UUID linkId, String actorName) {}
