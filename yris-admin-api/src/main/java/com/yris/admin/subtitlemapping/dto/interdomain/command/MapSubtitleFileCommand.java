package com.yris.admin.subtitlemapping.dto.interdomain.command;

/**
 * 회차에 자막 파일 주소를 직접 매다는 명령 — 재매핑도 같은 명령이다(멱등 갈아 끼움).
 *
 * @param animeId 대상 작품
 * @param episodeOrdinal 대상 통산 회차. 축에 있는지의 판정은 계약 몫이다 — 서버 선검사를 두지 않는다
 * @param fileUrl 매달 파일 주소. 값 검증(결손·스킴)도 계약 몫이다 — 같은 규칙을 두 벌 유지하지 않는다(ARCH §5)
 * @param actorName 수행자 이름 — 세션 유래만 허용된다(바디로 받으면 누구든 남의 이름으로 감사 열을 채운다)
 */
public record MapSubtitleFileCommand(
    long animeId, int episodeOrdinal, String fileUrl, String actorName) {}
