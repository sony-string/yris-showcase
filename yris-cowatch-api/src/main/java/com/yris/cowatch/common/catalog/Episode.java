package com.yris.cowatch.common.catalog;

import java.util.Comparator;
import java.util.List;
import java.util.Optional;

/**
 * 같이보기 회차. REST 작품 조회와 서버 안 조회(방·싱크·편성)가 같이 쓴다.
 *
 * <p>옛 네 칸({@code netflixVideoId}·{@code netflixUrl}·{@code urlStatus}·{@code runtimeSec})은 한 릴리스
 * 그대로 둔다 (ARCH-FDH-409 LD-4). 뜻이 그대로라 넷플릭스 링크에서 채운다. 서버 안 「링크 있음」은 모두 {@link #link(OttProvider)}를
 * 쓴다.
 *
 * @param cowatchEpisodeId 같이보기 회차 ID — 방이 회차를 가리키는 키
 * @param episodeId 이은 우리 회차 ID. 잇지 않았으면 null
 * @param number TMDB 시즌 안 화 번호
 * @param netflixVideoId 넷플릭스 영상 ID(옛 칸). 넷플릭스 링크가 없으면 null
 * @param netflixUrl 넷플릭스 주소(옛 칸). 넷플릭스 링크가 없으면 null
 * @param urlStatus {@code OK}·{@code MISSING}(옛 칸) — 넷플릭스 링크가 있으면 OK
 * @param runtimeSec 회차 길이(초, 옛 칸). 없으면 null
 * @param links 영상 코드가 있는 OTT 링크. {@link OttProvider} 선언 순, 없으면 빈 목록
 */
public record Episode(
    long cowatchEpisodeId,
    Long episodeId,
    int number,
    String netflixVideoId,
    String netflixUrl,
    String urlStatus,
    Integer runtimeSec,
    List<EpisodeLink> links) {

  private static final String URL_OK = "OK";

  public Episode {
    links =
        links == null
            ? List.of()
            : links.stream().sorted(Comparator.comparing(EpisodeLink::provider)).toList();
  }

  /**
   * 옛 일곱 칸 — 링크가 있으면({@code urlStatus} OK이고 넷플릭스 영상 ID가 있으면) 넷플릭스 링크 하나(길이 = 회차 길이, 구간 없음), 아니면 빈
   * 목록.
   */
  public Episode(
      long cowatchEpisodeId,
      Long episodeId,
      int number,
      String netflixVideoId,
      String netflixUrl,
      String urlStatus,
      Integer runtimeSec) {
    this(
        cowatchEpisodeId,
        episodeId,
        number,
        netflixVideoId,
        netflixUrl,
        urlStatus,
        runtimeSec,
        URL_OK.equals(urlStatus) && netflixVideoId != null
            ? List.of(
                new EpisodeLink(
                    OttProvider.NETFLIX, netflixVideoId, netflixUrl, runtimeSec, null, null))
            : List.of());
  }

  /**
   * @param provider OTT
   * @return 그 OTT 링크. 없으면(빈 칸·사라짐) 빈 값
   */
  public Optional<EpisodeLink> link(OttProvider provider) {
    return links.stream().filter(link -> link.provider() == provider).findFirst();
  }
}
