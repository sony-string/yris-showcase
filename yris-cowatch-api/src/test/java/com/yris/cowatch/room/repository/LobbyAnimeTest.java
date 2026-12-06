package com.yris.cowatch.room.repository;

import static org.assertj.core.api.Assertions.assertThat;

import com.yris.cowatch.common.catalog.AnimeTitle;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

/** 로비 작품 집계에 쓰는 작품 값의 모양. */
class LobbyAnimeTest {

  private static final JsonMapper JSON = JsonMapper.builder().build();

  @Test
  @DisplayName("요약의 이은 작품 ID와 작품명을 옮기고 JSON은 {animeId, title{ko, en}}이다")
  void carriesAnimeIdAndTitle() {
    LobbyAnime anime =
        LobbyAnime.of(
            new RoomSummary.Anime(
                17, 9L, new AnimeTitle("진격의 거인", "Attack on Titan"), "c.jpg", null));

    assertThat(JSON.writeValueAsString(anime))
        .isEqualTo("{\"animeId\":9,\"title\":{\"ko\":\"진격의 거인\",\"en\":\"Attack on Titan\"}}");
  }

  @Test
  @DisplayName("이은 작품이 없으면 animeId는 null로 싣는다")
  void keepsNullAnimeId() {
    LobbyAnime anime =
        LobbyAnime.of(new RoomSummary.Anime(23, null, new AnimeTitle("예시 작품", null), null, null));

    assertThat(JSON.writeValueAsString(anime))
        .isEqualTo("{\"animeId\":null,\"title\":{\"ko\":\"예시 작품\",\"en\":null}}");
  }

  @Test
  @DisplayName("작품명이 없으면 두 언어가 null인 객체로 둔다")
  void fillsMissingTitle() {
    assertThat(LobbyAnime.of(new RoomSummary.Anime(17, null, null, null, null)).title())
        .isEqualTo(new AnimeTitle(null, null));
  }
}
