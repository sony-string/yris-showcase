package com.yris.cowatch.discord.service;

import static com.yris.cowatch.common.catalog.OttProvider.COUPANG_PLAY;
import static com.yris.cowatch.common.catalog.OttProvider.NETFLIX;
import static com.yris.cowatch.common.catalog.OttProvider.TVING;
import static org.assertj.core.api.Assertions.assertThat;

import com.yris.cowatch.common.catalog.AnimeTitle;
import com.yris.cowatch.common.catalog.OttProvider;
import com.yris.cowatch.common.room.EpisodeRef;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 디스코드 이벤트 이름 규칙. 표시 이름의 {@code FDH-404 케이스 n}은 {@code
 * yris-docs/story/fdh-404-디스코드-편성-알림/fdh-404-디스코드-편성-알림/spec.md} §4 케이스 표 번호이고, {@code FDH-409 케이스
 * n}은 {@code yris-docs/story/fdh-409-같이보기-tving-지원/fdh-410-tving-계약-db/spec.md} §4 케이스 표 번호다.
 * FDH-404 케이스의 기대값은 OTT 이름이 들어간 꼴(FDH-409 §3.12)이다.
 */
class DiscordEventClientTest {

  private static final AnimeTitle TITLE = new AnimeTitle("진격의 거인", "Attack on Titan");

  @Test
  @DisplayName("FDH-404 케이스 12 — 시작=끝 · 같은 시즌 · 다른 시즌 · 시즌 없음 · 회차 없음")
  void ranges() {
    assertThat(DiscordEventClient.name(TITLE, ref(11, 1, 3), ref(11, 1, 3), NETFLIX))
        .isEqualTo("진격의 거인 1기 3화 · 넷플릭스 같이보기");
    assertThat(DiscordEventClient.name(TITLE, ref(11, 1, 3), ref(12, 1, 4), NETFLIX))
        .isEqualTo("진격의 거인 1기 3~4화 · 넷플릭스 같이보기");
    assertThat(DiscordEventClient.name(TITLE, ref(20, 1, 12), ref(21, 2, 1), NETFLIX))
        .isEqualTo("진격의 거인 1기 12화~2기 1화 · 넷플릭스 같이보기");
    assertThat(DiscordEventClient.name(TITLE, ref(11, null, 3), ref(12, null, 4), NETFLIX))
        .isEqualTo("진격의 거인 3~4화 · 넷플릭스 같이보기");
    assertThat(DiscordEventClient.name(TITLE, ref(11, null, null), ref(12, 1, 4), NETFLIX))
        .isEqualTo("진격의 거인 · 넷플릭스 같이보기");
  }

  @Test
  @DisplayName("FDH-404 케이스 12 — 한국어 작품명이 없으면 영어, 둘 다 없으면 (작품명 없음)")
  void titleFallback() {
    assertThat(
            DiscordEventClient.name(new AnimeTitle(" ", "Attack on Titan"), one(), one(), NETFLIX))
        .isEqualTo("Attack on Titan 1기 3화 · 넷플릭스 같이보기");
    assertThat(DiscordEventClient.name(null, one(), one(), NETFLIX))
        .isEqualTo("(작품명 없음) 1기 3화 · 넷플릭스 같이보기");
  }

  @Test
  @DisplayName("FDH-404 케이스 12·FDH-409 케이스 76 — 120자 작품명은 잘라 …를 붙여 이름을 100자에 맞춘다, OTT 이름은 남는다")
  void truncatesLongTitle() {
    String name =
        DiscordEventClient.name(
            new AnimeTitle("가".repeat(120), null), one(), ref(12, 1, 4), NETFLIX);

    assertThat(name).hasSize(DiscordEventClient.NAME_LIMIT).endsWith("가… 1기 3~4화 · 넷플릭스 같이보기");
  }

  @Test
  @DisplayName("FDH-404 케이스 12 — 자를 때 서로게이트 쌍을 가르지 않는다(글자는 코드 포인트로 센다)")
  void truncatesByCodePoint() {
    String name =
        DiscordEventClient.name(new AnimeTitle("😀".repeat(120), null), one(), one(), NETFLIX);

    assertThat(name.codePointCount(0, name.length())).isEqualTo(DiscordEventClient.NAME_LIMIT);
    assertThat(name).endsWith("😀… 1기 3화 · 넷플릭스 같이보기");
  }

  @Test
  @DisplayName("FDH-409 케이스 75 — 이름의 작품·회차 뒤에 편성 OTT 이름을 넣는다(넷플릭스 · TVING, 회차 범위가 없어도)")
  void ottNameAfterRange() {
    assertThat(DiscordEventClient.name(TITLE, ref(11, 1, 3), ref(12, 1, 4), NETFLIX))
        .isEqualTo("진격의 거인 1기 3~4화 · 넷플릭스 같이보기");
    assertThat(DiscordEventClient.name(TITLE, ref(11, 1, 3), ref(12, 1, 4), TVING))
        .isEqualTo("진격의 거인 1기 3~4화 · TVING 같이보기");
    assertThat(DiscordEventClient.name(TITLE, one(), one(), TVING))
        .isEqualTo("진격의 거인 1기 3화 · TVING 같이보기");
    assertThat(DiscordEventClient.name(TITLE, ref(11, null, null), ref(12, null, null), TVING))
        .isEqualTo("진격의 거인 · TVING 같이보기");
    assertThat(DiscordEventClient.name(TITLE, ref(11, 1, 3), ref(12, 1, 4), COUPANG_PLAY))
        .isEqualTo("진격의 거인 1기 3~4화 · 쿠팡플레이 같이보기");
  }

  @Test
  @DisplayName("FDH-409 케이스 76 — TVING 편성도 작품명만 잘라 100자에 맞추고 회차 범위·OTT 이름·같이보기는 그대로다")
  void truncatesTvingName() {
    String name =
        DiscordEventClient.name(new AnimeTitle("가".repeat(120), null), one(), ref(12, 1, 4), TVING);
    String emoji =
        DiscordEventClient.name(new AnimeTitle("😀".repeat(120), null), one(), one(), TVING);

    assertThat(name).hasSize(DiscordEventClient.NAME_LIMIT).endsWith("가… 1기 3~4화 · TVING 같이보기");
    assertThat(emoji.codePointCount(0, emoji.length())).isEqualTo(DiscordEventClient.NAME_LIMIT);
    assertThat(emoji).endsWith("😀… 1기 3화 · TVING 같이보기");
  }

  @Test
  @DisplayName("FDH-409 케이스 75·#66 — OTT 이름 글자는 로비 카드와 같다(넷플릭스 · TVING · 쿠팡플레이), 모든 OTT에 이름이 있다")
  void ottNames() {
    assertThat(DiscordEventClient.ottName(NETFLIX)).isEqualTo("넷플릭스");
    assertThat(DiscordEventClient.ottName(TVING)).isEqualTo("TVING");
    assertThat(DiscordEventClient.ottName(COUPANG_PLAY)).isEqualTo("쿠팡플레이");
    for (OttProvider provider : OttProvider.values()) {
      assertThat(DiscordEventClient.ottName(provider)).isNotBlank();
    }
  }

  private static EpisodeRef one() {
    return ref(11, 1, 3);
  }

  private static EpisodeRef ref(long id, Integer season, Integer episode) {
    return new EpisodeRef(id, season, episode);
  }
}
