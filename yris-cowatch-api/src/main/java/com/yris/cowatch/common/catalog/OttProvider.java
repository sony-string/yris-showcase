package com.yris.cowatch.common.catalog;

import java.util.Optional;
import java.util.regex.Pattern;

/**
 * 같이보기가 지원하는 OTT(SPEC-FDH-409-cowatch-api §3.9). 방·편성의 OTT, 회차 링크의 OTT, 싱크 상태 {@code
 * ott.provider}가 모두 이 이름({@link #name()})을 쓴다.
 *
 * <p>선언 순서가 작품 조회 {@code links}의 순서다(NETFLIX, TVING, COUPANG_PLAY). 영상 코드 형식은 DB {@code
 * cowatch_episode_link_video_format_check}(V30)와 같은 식이다 — 한쪽을 바꾸면 둘을 함께 고친다. TVING은 회차 {@code E}
 * 9자리와 영화 {@code M} 1~9자리(FDH-409 SD-40, 옛 영화는 {@code M38433}처럼 짧다)를 받는다.
 */
public enum OttProvider {
  NETFLIX("https://www.netflix.com/watch/", "", "^[0-9]{1,20}$"),
  TVING("https://www.tving.com/player/", "", "^(E[0-9]{9}|M[0-9]{1,9})$"),

  /**
   * 쿠팡플레이(yris-cowatch-extension#66) — 작품·회차 코드 모두 소문자 UUID. 재생 주소는 {@code /play/<회차
   * UUID>/episode}다 ({@code /play/<UUID>}만 열어도 쿠팡이 꼬리를 붙인다).
   */
  COUPANG_PLAY(
      "https://www.coupangplay.com/play/",
      "/episode",
      "^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$");

  private final String watchUrlPrefix;
  private final String watchUrlSuffix;
  private final Pattern videoIdFormat;

  OttProvider(String watchUrlPrefix, String watchUrlSuffix, String videoIdFormat) {
    this.watchUrlPrefix = watchUrlPrefix;
    this.watchUrlSuffix = watchUrlSuffix;
    this.videoIdFormat = Pattern.compile(videoIdFormat);
  }

  /**
   * @param videoId 이 OTT의 영상 코드
   * @return 시청 주소(주소 머리 + 코드 + 주소 꼬리)
   */
  public String watchUrl(String videoId) {
    return watchUrlPrefix + videoId + watchUrlSuffix;
  }

  /**
   * @param videoId 영상 코드 후보. null이면 거짓
   * @return 이 OTT의 영상 코드 형식이면 참
   */
  public boolean isVideoId(String videoId) {
    return videoId != null && videoIdFormat.matcher(videoId).matches();
  }

  /**
   * 와이어·Redis 글자를 읽는다 — 대소문자를 그대로 본다({@code "tving"}은 모름).
   *
   * @param name OTT 이름 글자. null이면 빈 값
   * @return 모르는 이름이면 빈 값
   */
  public static Optional<OttProvider> parse(String name) {
    if (name == null) {
      return Optional.empty();
    }
    for (OttProvider provider : values()) {
      if (provider.name().equals(name)) {
        return Optional.of(provider);
      }
    }
    return Optional.empty();
  }

  /**
   * 칸이 없던 때 쓴 값(롤링 중 옛 태스크가 쓴 Redis 값, 옛 요청)을 읽는다.
   *
   * @param name OTT 이름 글자. null·빈 글자·모르는 이름이면 {@link #NETFLIX}
   */
  public static OttProvider orNetflix(String name) {
    return parse(name).orElse(NETFLIX);
  }
}
