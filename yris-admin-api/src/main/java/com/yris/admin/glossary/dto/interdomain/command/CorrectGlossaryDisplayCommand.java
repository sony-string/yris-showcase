package com.yris.admin.glossary.dto.interdomain.command;

/**
 * 표기 교정 — <strong>즉시 반영이 아니라 명령 적재</strong>다.
 *
 * <p>적재된 명령을 다음 증분 잡이 소화해 그 등재의 한국어 표기를 갱신한다. 그래서 이 요청이 성공해도 목록의 표기는 그대로이고, 대신 그 행에 소화 대기와 적재한 후 값이
 * 붙는다.
 *
 * @param animeId 대상 작품
 * @param entityId 교정할 등재의 엔티티 식별자 — 목록 행이 준 값을 그대로 되돌려받는다
 * @param displayKo 확정할 한국어 표기. 비었거나 공백뿐이면 거절한다
 * @param actorName 교정자 — 인증 컨텍스트에서 온다
 */
public record CorrectGlossaryDisplayCommand(
    long animeId, String entityId, String displayKo, String actorName) {}
