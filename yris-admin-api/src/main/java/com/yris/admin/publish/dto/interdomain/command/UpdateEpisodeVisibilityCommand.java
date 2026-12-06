package com.yris.admin.publish.dto.interdomain.command;

/**
 * 회차 공개 토글 — 회차 축 한 값만 바꾼다.
 *
 * <p>두 입구가 같은 명령을 만든다(SD-10): 게시 패널의 「이 회차 가리기」와 공개 상태 리스트의 행. 그래서 명령에 «어디서 눌렀나»가 없다 — 있으면 두 입구가 다른
 * 결과를 낼 수 있는 자리가 생긴다.
 *
 * @param animeId 대상 작품 — 회차 소속 판정의 스코프다
 * @param episodeId 대상 회차
 * @param status 요청된 노출 상태 — {@code opened}·{@code closed} 둘 중 하나여야 한다
 */
public record UpdateEpisodeVisibilityCommand(long animeId, long episodeId, String status) {}
