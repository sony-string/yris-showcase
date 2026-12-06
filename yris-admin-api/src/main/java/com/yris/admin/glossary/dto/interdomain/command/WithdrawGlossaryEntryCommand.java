package com.yris.admin.glossary.dto.interdomain.command;

/**
 * 등재 철회 — 고쳐 쓸 표기가 애초에 없는 잘못된 등재의 구제다.
 *
 * <p>교정과 다른 갈래다. 표기가 틀렸으면 교정이고, 등재 자체가 잘못이면 이쪽이다. 되살리는 수단은 표기 교정(= 재등재) 하나뿐이라 기계 재산출이 철회를 풀지 못한다.
 *
 * @param animeId 대상 작품
 * @param entityId 물릴 등재의 엔티티 식별자
 * @param reason 철회 사유 — <strong>필수</strong>다. 감사 전용 자유 서식이며 기계가 소화하지 않는다
 * @param actorName 철회자 — 인증 컨텍스트에서 온다
 */
public record WithdrawGlossaryEntryCommand(
    long animeId, String entityId, String reason, String actorName) {}
