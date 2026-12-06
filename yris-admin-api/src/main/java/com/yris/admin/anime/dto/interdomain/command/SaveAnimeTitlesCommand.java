package com.yris.admin.anime.dto.interdomain.command;

/**
 * 작품 제목 저장 명령 — 비거나 공백뿐인 언어는 «손대지 않음»이다.
 *
 * @param actorName 세션의 어드민 이름. 한국어 교정 계약의 감사 열에 실린다 — 본문으로 받지 않는다
 */
public record SaveAnimeTitlesCommand(
    long animeId, String titleKo, String titleEn, String actorName) {}
