package com.yris.admin.publish.dto.interdomain.command;

/**
 * 메타 게시 실행 — 대상은 작품 하나다.
 *
 * <p>수행자를 싣지 않는다. 이 실행이 남기는 것은 서빙 축의 행과 시각 하나뿐이고 그 축에 감사 열이 없어 적을 자리가 없다(ARCH-FDH-146 §6 D-10 —
 * NFR-3 부분 미충족). 계약 함수를 부르는 블록 게시와 갈리는 지점이다.
 *
 * <p>경계도 회차 목록도 싣지 않는다. 대상은 언제나 «지금 계약이 아는 회차 전량»이고, 그 모수를 화면이 고를 수 있게 하면 «절반만 적재된 작품»이 만들어진다.
 *
 * @param animeId 적재 대상 작품
 */
public record PublishMetaCommand(long animeId) {}
