package com.yris.admin.glossary.dto.interdomain.command;

/**
 * 미소화 교정 명령의 회수 — 지목하는 것이 명령이 아니라 <strong>등재 행</strong>이다.
 *
 * <p>어드민이 화면에서 보는 것은 「이 행에 대기가 걸려 있다」이지 명령 번호가 아니다. 그래서 회수도 등재를 지목하고, 그 등재에 걸린 미소화 명령 전량이 취소 대상이
 * 된다.
 *
 * @param animeId 대상 작품
 * @param entityId 대기를 풀 등재의 엔티티 식별자
 * @param actorName 회수자 — 인증 컨텍스트에서 온다
 */
public record CancelGlossaryCorrectionCommand(long animeId, String entityId, String actorName) {}
