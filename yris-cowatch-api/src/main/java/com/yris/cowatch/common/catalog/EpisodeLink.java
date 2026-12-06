package com.yris.cowatch.common.catalog;

import java.util.List;

/**
 * 회차 하나의 OTT 링크 하나(SPEC-FDH-409-cowatch-api §3.3) — 영상 코드가 있는 링크만 싣는다(사라짐 모양은 싣지 않는다).
 *
 * @param provider OTT
 * @param videoId 그 OTT 영상 코드({@link OttProvider#isVideoId} 형식)
 * @param url 그 OTT 시청 주소 + 영상 코드
 * @param runtimeSec 링크 길이(초). 링크 길이가 비면 회차 길이, 둘 다 비면 null
 * @param openingSec 오프닝 {@code [시작, 끝]} 초. 없으면 null
 * @param recapSec 요약 {@code [시작, 끝]} 초. 없으면 null
 */
public record EpisodeLink(
    OttProvider provider,
    String videoId,
    String url,
    Integer runtimeSec,
    List<Integer> openingSec,
    List<Integer> recapSec) {

  public EpisodeLink {
    openingSec = openingSec == null ? null : List.copyOf(openingSec);
    recapSec = recapSec == null ? null : List.copyOf(recapSec);
  }

  /**
   * 길이만 있는 링크 — 시청 주소는 OTT에서 만든다.
   *
   * @param provider OTT
   * @param videoId 영상 코드
   * @param runtimeSec 길이(초), 없으면 null
   */
  public static EpisodeLink of(OttProvider provider, String videoId, Integer runtimeSec) {
    return new EpisodeLink(provider, videoId, provider.watchUrl(videoId), runtimeSec, null, null);
  }

  /**
   * 구간 두 칸을 배열 하나로 — 두 칸이 비면 null(DB가 한쪽만 빈 구간을 받지 않는다).
   *
   * @param start 시작 초
   * @param end 끝 초
   */
  public static List<Integer> interval(Integer start, Integer end) {
    return start == null || end == null ? null : List.of(start, end);
  }
}
