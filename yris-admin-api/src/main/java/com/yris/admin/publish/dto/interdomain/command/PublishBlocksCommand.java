package com.yris.admin.publish.dto.interdomain.command;

/**
 * 블록 게시 실행 — 대상은 한 <strong>경계</strong>이고 언어를 가르지 않는다(SD-3).
 *
 * <p>올릴 뷰를 화면이 고르지 않는다. 자격 판정은 승격 큐 표면의 술어가 이미 했고(격리·억제·철회·지나간 판), 어드민이 목록에서 일부만 고르게 하면 그 술어를 화면이
 * 다시 구현하게 된다.
 *
 * @param animeId 대상 작품
 * @param boundaryN 대상 경계 회차 — 게시본 키의 {@code N}이 되는 값이다
 * @param actorName 수행자. <strong>세션에서만</strong> 온다 — 바디로 받으면 누구든 남의 이름으로 계약의 감사 열을 채운다
 */
public record PublishBlocksCommand(long animeId, int boundaryN, String actorName) {}
