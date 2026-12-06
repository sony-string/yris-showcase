package com.yris.admin.anime.dto.interdomain.query;

/**
 * 후보 조회 입력.
 *
 * <p>검색어를 <strong>그대로</strong> 나른다 — 번역하거나 2차 질의를 붙이지 않는다. 한국어로는 AniList 후보가 나오지 않는 것이 사실이지만(실측:
 * {@code 원피스} 0건, {@code One Piece}·{@code ワンピース} 정상), 그 사정을 서버가 추측으로 메우면 «무엇으로 찾았는지»를 사람이 알 수 없게
 * 된다. 안내는 화면이 한다(FDH-175).
 *
 * <p>검증 값을 담지 않는다 — 빈 검색어 판정은 service의 일이다({@code @Valid}에 맡기면 계약이 정한 슬러그가 응답에 나오지 않는다).
 */
public record ExternalAnimeCandidateQuery(String searchTerm) {}
