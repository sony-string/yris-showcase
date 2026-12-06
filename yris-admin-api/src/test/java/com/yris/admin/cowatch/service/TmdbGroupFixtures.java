package com.yris.admin.cowatch.service;

import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import com.yris.admin.cowatch.service.TmdbTvClient.EpisodeGroup;
import com.yris.admin.cowatch.service.TmdbTvClient.GroupEpisode;
import com.yris.admin.cowatch.service.TmdbTvClient.GroupPart;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

/**
 * TMDB 에피소드 그룹 픽스처 — 프리렌(209867)의 TMDB 응답(2026-10-12)을 판정·번호에 쓰는 칸만 남겨 줄인 것({@code
 * testFixtures/resources/cowatch/tmdb/}).
 *
 * <p>그룹 「Seasons」({@value #SEASONS})는 묶음 배열이 Season 1·Specials·Season 2 순이고(order 순이 아님) 회차 {@code
 * order}는 0부터다. 실제 응답 모양 그대로 {@link TmdbTvClient}로 읽어 해석까지 함께 지난다.
 */
final class TmdbGroupFixtures {

  static final long FRIEREN_TMDB = 209_867L;

  /** 「Seasons」 — 특별편 26·1시즌 28·2시즌 10화. */
  static final String SEASONS = "679231eba8ce3489ceb57efc";

  /** 「Cours」 — 16·12·10화. */
  static final String COURS = "64f988c1ffc9de00c4a24917";

  /** 「Story Arcs」 — 6·5·6·11·5·3·2화. */
  static final String STORY_ARCS = "696a7b974aca138d0ad7e833";

  private TmdbGroupFixtures() {}

  static String read(String name) {
    try (InputStream in =
        TmdbGroupFixtures.class.getResourceAsStream("/cowatch/tmdb/" + name + ".json")) {
      if (in == null) {
        throw new IllegalStateException("fixture not found: " + name);
      }
      return new String(in.readAllBytes(), StandardCharsets.UTF_8);
    } catch (IOException exception) {
      throw new UncheckedIOException(exception);
    }
  }

  /** 프리렌 그룹 하나 — 줄인 TMDB 응답을 실제 클라이언트로 읽는다. */
  static EpisodeGroup frierenGroup(String groupId) {
    RestClient.Builder builder = RestClient.builder().baseUrl("https://api.themoviedb.org");
    MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
    server
        .expect(requestTo(containsString("/3/tv/episode_group/" + groupId)))
        .andRespond(
            withSuccess(
                read("frieren-209867-episode-group-" + groupId), MediaType.APPLICATION_JSON));
    try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
      TmdbTvClient client = new TmdbTvClient(builder.build(), new ProviderCallRunner(executor));
      return client
          .fetchEpisodeGroup(groupId, CollectDeadline.startingNow(Clock.systemUTC()))
          .orElseThrow();
    }
  }

  /**
   * 손으로 만든 그룹 — 묶음마다 {@code order}와 회차 TMDB 번호 목록(회차 order는 자리 순).
   *
   * @param parts 묶음마다 {@code {order, season, firstEpisode, lastEpisode}}
   */
  static EpisodeGroup group(String groupId, int[]... parts) {
    List<GroupPart> built = new ArrayList<>();
    for (int[] part : parts) {
      List<GroupEpisode> episodes = new ArrayList<>();
      for (int number = part[2]; number <= part[3]; number++) {
        episodes.add(new GroupEpisode(part[1], number, number - part[2], FRIEREN_TMDB));
      }
      built.add(new GroupPart(part[0], List.copyOf(episodes)));
    }
    return new EpisodeGroup(groupId, "group " + groupId, 6, List.copyOf(built));
  }
}
