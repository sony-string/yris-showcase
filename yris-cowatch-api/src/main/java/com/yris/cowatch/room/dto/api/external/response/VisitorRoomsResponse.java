package com.yris.cowatch.room.dto.api.external.response;

import com.yris.cowatch.common.catalog.AnimeTitle;
import java.util.List;

/**
 * 비회원 로비 목록 한 페이지.
 *
 * @param items 방 요약
 * @param facets 작품 후보
 * @param nextCursor 다음 페이지 커서 — 해석하지 않고 그대로 되돌려 보낸다. 끝이면 null
 * @param total 필터·검색을 모두 적용한 방 수
 */
public record VisitorRoomsResponse(
    List<LobbyRoomResponse> items, Facets facets, String nextCursor, long total) {

  /**
   * 작품 후보.
   *
   * @param animes 방 수 많은 순, 같으면 같이보기 작품 ID 순
   */
  public record Facets(List<Anime> animes) {}

  /**
   * 작품 후보 한 줄.
   *
   * @param cowatchTitleId 같이보기 작품 — 작품 필터의 값이다
   * @param animeId 이은 우리 가이드 작품 ID — 가이드 있음·없음 표시에 쓴다. 없으면 null
   * @param title 작품명 두 언어
   * @param roomCount 열린 방 수
   */
  public record Anime(long cowatchTitleId, Long animeId, AnimeTitle title, long roomCount) {}
}
