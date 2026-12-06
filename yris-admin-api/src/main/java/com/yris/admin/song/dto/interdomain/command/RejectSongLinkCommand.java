package com.yris.admin.song.dto.interdomain.command;

import java.util.UUID;

/**
 * 후보 반려 — 명령 적재이고 사유를 받지 않는다(SD-5 — 계약의 {@code reason}은 비워 보낸다).
 *
 * @param animeId 경로의 작품 — 링크 행의 작품과 어긋나면 부재로 판정한다
 * @param linkId 반려할 링크 행
 * @param actorName 판정자 — 인증 컨텍스트에서 온다
 */
public record RejectSongLinkCommand(long animeId, UUID linkId, String actorName) {}
