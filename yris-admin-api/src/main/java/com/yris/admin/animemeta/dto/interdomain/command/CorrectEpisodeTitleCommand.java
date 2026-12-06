package com.yris.admin.animemeta.dto.interdomain.command;

/**
 * 회차 제목 한 칸 교정 — 파이프라인과 서빙 <strong>양쪽</strong>에 쓴다.
 *
 * <p><strong>한 요청이 한 칸을 확정한다.</strong> EN·KO가 각각 독립으로 저장되므로 화면이 두 칸을 고쳤으면 요청 두 건을 보낸다 — 한 칸이 실패해도
 * 다른 칸의 결과가 가려지지 않는다.
 *
 * @param animeId 대상 작품
 * @param episodeOrdinal 통산 회차 번호. 계약의 회차 축에 실재해야 하고, 없으면 계약이 거부한다
 * @param field 고칠 칸 — 영어인가 한국어인가
 * @param value 넣을 제목
 * @param actorName 교정자 — 인증 컨텍스트에서 온다
 */
public record CorrectEpisodeTitleCommand(
    long animeId, int episodeOrdinal, String field, String value, String actorName) {}
