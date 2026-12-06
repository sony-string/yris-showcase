package com.yris.admin.cowatch.service;

import java.util.List;

/**
 * 어드민 확장이 모은 넷플릭스 작품 하나(SPEC §3.5 {@code CollectedTitle}) — 검사를 마친 올리기 본문이다.
 *
 * <p>회차 순서가 곧 끼우는 순서다(시즌 순, 화 순, LD-8). 작품명·회차 제목은 대조와 응답에만 쓰고 저장·로그에 남기지 않는다(NFR-2).
 *
 * @param title 대조용 넷플릭스 작품명 — 없을 수 있다
 */
record CollectedTitle(long netflixTitleId, String title, List<Episode> episodes) {

  CollectedTitle {
    episodes = List.copyOf(episodes);
  }

  /** L_T — 올린 순서 그대로의 회차 ID. */
  List<Long> videoIds() {
    return episodes.stream().map(Episode::videoId).toList();
  }

  /** 모은 회차 한 줄. 시즌 이름·제목은 없을 수 있다. */
  record Episode(long videoId, String seasonName, int number, String title) {}
}
