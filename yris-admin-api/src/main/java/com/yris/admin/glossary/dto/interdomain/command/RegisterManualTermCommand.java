package com.yris.admin.glossary.dto.interdomain.command;

/**
 * 비인물 용어의 수기 사전 등재 — <strong>즉시 반영</strong>이다.
 *
 * <p>계약이 정규화 표면 기준 upsert라 신규 등재·표기 교정·철회 해제가 모두 이 한 요청이다. 대상이 이미 있는지로 갈리는 분기를 두지 않는 것이 계약의 설계이므로
 * 「없는 표면을 고쳤다」는 오류가 성립하지 않는다.
 *
 * @param animeId 대상 작품
 * @param surfaceEn 등재할 원 표면. 유일성은 이 값을 정규화한 키로 판정한다
 * @param displayKo 그 표면에 못 박을 한국어 표기. 재등재하면 이 값이 덮인다
 * @param actorName 등재자 — 인증 컨텍스트에서 온다
 */
public record RegisterManualTermCommand(
    long animeId, String surfaceEn, String displayKo, String actorName) {}
