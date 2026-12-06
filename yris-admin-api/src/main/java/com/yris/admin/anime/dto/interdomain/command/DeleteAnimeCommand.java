package com.yris.admin.anime.dto.interdomain.command;

/**
 * 작품 삭제의 service 입력.
 *
 * <p>행위자 이름이 함께 드는 것은 철회 계약이 그것을 <strong>필수로</strong> 요구하기 때문이다 — 누가 물렀는지가 감사로 남지 않으면 계약이 거부한다.
 * 사유({@code reason})는 받지 않는다: 화면에 그 입력이 없고, 계약도 감사 전용 자유 서식이라 비워도 되는 값이다.
 */
public record DeleteAnimeCommand(Long animeId, String actorName) {}
