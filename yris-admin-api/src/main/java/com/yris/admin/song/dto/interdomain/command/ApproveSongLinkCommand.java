package com.yris.admin.song.dto.interdomain.command;

import java.util.UUID;

/**
 * 후보 승인 — <strong>즉시 반영이 아니라 명령 적재</strong>다(SD-11 링크 층).
 *
 * <p>다음 증분 잡이 소화해 그 링크를 사용 중으로 세우고, 같은 자리의 기존 사용 중 행은 대체 소화가 자동 기각한다.
 *
 * @param animeId 경로의 작품 — 링크 행의 작품과 어긋나면 부재로 판정한다
 * @param linkId 승인할 링크 행
 * @param actorName 판정자 — 인증 컨텍스트에서 온다
 */
public record ApproveSongLinkCommand(long animeId, UUID linkId, String actorName) {}
