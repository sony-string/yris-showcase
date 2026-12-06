package com.yris.cowatch.common.catalog;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** OTT 목록·시청 주소·영상 코드 형식. 영상 코드 형식은 DB {@code cowatch_episode_link_video_format_check}(V30)와 같다. */
class OttProviderTest {

  private static final String UUID = "21d1ec6a-7c50-402e-acda-8bf722bf65af";

  @Test
  @DisplayName("#66 — 선언 순서(= links 순서)는 NETFLIX·TVING·COUPANG_PLAY다")
  void declarationOrder() {
    assertThat(OttProvider.values())
        .containsExactly(OttProvider.NETFLIX, OttProvider.TVING, OttProvider.COUPANG_PLAY);
  }

  @Test
  @DisplayName("#66 — 시청 주소: 넷플릭스·TVING은 머리 + 코드, 쿠팡플레이는 /play/<회차 UUID>/episode")
  void watchUrls() {
    assertThat(OttProvider.NETFLIX.watchUrl("81000201"))
        .isEqualTo("https://www.netflix.com/watch/81000201");
    assertThat(OttProvider.TVING.watchUrl("E003278306"))
        .isEqualTo("https://www.tving.com/player/E003278306");
    assertThat(OttProvider.COUPANG_PLAY.watchUrl(UUID))
        .isEqualTo("https://www.coupangplay.com/play/" + UUID + "/episode");
  }

  @Test
  @DisplayName("#66 — 쿠팡플레이 영상 코드는 소문자 UUID만이다")
  void coupangPlayVideoId() {
    assertThat(OttProvider.COUPANG_PLAY.isVideoId(UUID)).isTrue();
    assertThat(OttProvider.TVING.isVideoId(UUID)).isFalse();
    assertThat(OttProvider.NETFLIX.isVideoId(UUID)).isFalse();
    assertThat(OttProvider.TVING.isVideoId("M38433")).as("V29 TVING 영화 코드는 그대로").isTrue();
    assertThat(OttProvider.COUPANG_PLAY.isVideoId("M38433")).isFalse();
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "21D1EC6A-7C50-402E-ACDA-8BF722BF65AF",
        "21d1ec6a7c50402eacda8bf722bf65af",
        "21d1ec6a-7c50-402e-acda-8bf722bf65a",
        "21d1ec6a-7c50-402e-acda-8bf722bf65afa",
        "21d1ec6a-7c50-402e-acda-8bf722bf65ag",
        "E003278306",
        "81000201",
        ""
      })
  @DisplayName("#66 — 대문자·하이픈 없음·길이 틀림·hex 밖 글자·다른 OTT 코드는 쿠팡플레이 영상 코드가 아니다")
  void rejectsNonUuid(String videoId) {
    assertThat(OttProvider.COUPANG_PLAY.isVideoId(videoId)).isFalse();
  }

  @Test
  @DisplayName("#66 — 와이어 글자 COUPANG_PLAY는 읽고, 소문자·옛 이름은 모른다")
  void parse() {
    assertThat(OttProvider.parse("COUPANG_PLAY")).contains(OttProvider.COUPANG_PLAY);
    assertThat(OttProvider.parse("coupang_play")).isEmpty();
    assertThat(OttProvider.parse("COUPANG")).isEmpty();
    assertThat(OttProvider.orNetflix("COUPANG")).isEqualTo(OttProvider.NETFLIX);
  }
}
