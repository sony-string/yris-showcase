package com.yris.core.guide;

import static org.assertj.core.api.Assertions.assertThat;

import com.yris.core.support.GuideIntegrationTestSupport;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * 가이드 조회 (FDH-116 · SPEC-FDH-7-serving §4 케이스 1~14 · 18~20).
 *
 * <p>C-1 연결 케이스(9·10·11)는 게이팅 불변식 검증이라 회귀에서 제외 불가다.
 *
 * <p>{@code cleanup 케이스 n}은 SPEC-FDH-146-season-axis-cleanup §4.1 번호다 — 위 서빙 케이스 번호와 다른 계열이다.
 */
class GuideQueryIntegrationTest extends GuideIntegrationTestSupport {

  private static final ObjectMapper JSON = new ObjectMapper();

  private JsonNode bodyJson(MvcTestResult result) {
    return JSON.readTree(bodyOf(result));
  }

  @Nested
  @DisplayName("정상 조회")
  class Success {

    @Test
    @DisplayName("케이스 1 — 전 필드가 §3.2 원천대로 조립된다 · blocks는 SK 오름차순")
    void assemblesAllFields() {
      jdbcTemplate.update(
          "update anime set genre_code = 'fantasy', total_episodes = 28 where id = ?", frieren);
      setEpisodeTitle(frieren, 2, 5, "결전", "The Decisive Battle");
      setEpisodeTitle(frieren, 2, 4, "마차 여정", "Wagon Ride");
      views.putMeta(frieren, 17); // S2E5 = 12 + 5 = 통산 17
      views.putSimpleBlock(frieren, "ko", 17, "clue-board");
      views.putSimpleBlock(frieren, "ko", 17, "battle-record");
      views.putSimpleBlock(frieren, "ko", 17, "episode-summary");
      views.putSimpleBlock(frieren, "ko", 17, "season-summary");
      views.putSimpleBlock(frieren, "ko", 17, "world-memo");

      MvcTestResult result = getGuide(frieren, "2", "5", "ko");

      assertThat(result).hasStatus(HttpStatus.OK);
      JsonNode body = bodyJson(result);
      assertThat(body.get("anime").get("animeId").asLong()).isEqualTo(frieren);
      assertThat(body.get("anime").get("title").asString()).isEqualTo("장송의 프리렌");
      assertThat(body.get("anime").get("coverAssetUrl").asString())
          .startsWith("https://cdn.test.example/");
      assertThat(body.get("anime").get("totalEpisodes").asInt()).isEqualTo(28);
      assertThat(body.get("anime").get("genreCode").asString()).isEqualTo("fantasy");
      assertThat(body.get("anime").has("isCompleted")).isFalse(); // R-7 — 완결 여부 필드 없음
      assertThat(body.get("episode").get("seasonNumber").asInt()).isEqualTo(2);
      assertThat(body.get("episode").get("episodeNumber").asInt()).isEqualTo(5);
      assertThat(body.get("episode").get("title").asString()).isEqualTo("결전");
      assertThat(body.get("episode").get("prev").get("episodeNumber").asInt()).isEqualTo(4);
      assertThat(body.get("episode").get("prev").get("title").asString()).isEqualTo("마차 여정");
      assertThat(body.get("episode").get("next").get("episodeNumber").asInt()).isEqualTo(6);
      assertThat(body.get("episode").get("next").get("title").isNull()).isTrue(); // 제목 미시딩
      assertThat(body.get("publishedCeiling").get("seasonNumber").asInt()).isEqualTo(2);
      assertThat(body.get("publishedCeiling").get("episodeNumber").asInt()).isEqualTo(5);
      // SK(blockType) 오름차순 그대로 — 서빙이 순서를 만들지 않는다.
      List<String> types =
          body.get("blocks").valueStream().map(b -> b.get("type").asString()).toList();
      assertThat(types)
          .containsExactly(
              "battle-record", "clue-board", "episode-summary", "season-summary", "world-memo");
    }

    @Test
    @DisplayName("케이스 2 — payload 무변환: 서빙이 모르는 필드가 그대로 보존된다")
    void passesPayloadThroughUntouched() {
      String payload =
          """
          {"view":{"summary":"요약","unknownField":{"nested":[1,2,3]},"실험적필드":"보존"},
           "fillerOverlay":{"view":{"badge":"필러","futureKey":true}}}
          """;
      views.putMeta(frieren, 3);
      views.putBlock(frieren, "ko", 3, "episode-summary", payload);

      JsonNode body = bodyJson(getGuide(frieren, "1", "3", "ko"));

      JsonNode block = body.get("blocks").get(0);
      JsonNode expected = JSON.readTree(payload);
      assertThat(block.get("view")).isEqualTo(expected.get("view"));
      assertThat(block.get("fillerOverlay")).isEqualTo(expected.get("fillerOverlay"));
      assertThat(block.get("view").get("unknownField").get("nested").get(2).asInt()).isEqualTo(3);
    }

    /** 키를 그대로 내면 브라우저가 그 값을 웹 기준 상대 경로로 읽어 이미지가 전부 깨진다. */
    @Test
    @DisplayName("케이스 2b — 인물 관계도의 이미지 키는 에셋 도메인을 붙인 절대 URL로 나간다")
    void resolvesCharacterImageKeys() {
      String key = "character/21/21:character:frieren.3f9a1c2b7d8e4f60.img";
      String payload =
          """
          {"view":{"imageMode":"image","futureKey":true,"characters":[
             {"name":"프리렌","image":"%1$s","unknownField":[1,2]},
             {"name":"페른"},
             {"name":"슈타르크","image":""}]},
           "fillerOverlay":{"view":{"characters":[{"name":"프리렌","image":"%1$s"}]}}}
          """
              .formatted(key);
      views.putMeta(frieren, 3);
      views.putBlock(frieren, "ko", 3, "character-graph", payload);

      JsonNode block = bodyJson(getGuide(frieren, "1", "3", "ko")).get("blocks").get(0);

      String url = "https://cdn.test.example/" + key;
      JsonNode characters = block.get("view").get("characters");
      assertThat(characters.get(0).get("image").asString()).isEqualTo(url);
      assertThat(characters.get(1).has("image")).isFalse();
      assertThat(characters.get(2).has("image")).isFalse();
      assertThat(
              block
                  .get("fillerOverlay")
                  .get("view")
                  .get("characters")
                  .get(0)
                  .get("image")
                  .asString())
          .isEqualTo(url);
      // 이미지 값 외에는 그대로다 — 서빙이 모르는 필드까지.
      assertThat(block.get("view").get("imageMode").asString()).isEqualTo("image");
      assertThat(block.get("view").get("futureKey").asBoolean()).isTrue();
      assertThat(characters.get(0).get("unknownField").get(1).asInt()).isEqualTo(2);
    }

    @Test
    @DisplayName("케이스 2c — 인물 관계도가 아닌 블록은 같은 모양의 값이 있어도 그대로다")
    void leavesOtherBlocksUntouched() {
      String payload =
          """
          {"view":{"characters":[{"name":"프리렌","image":"character/21/key.img"}]}}
          """;
      views.putMeta(frieren, 3);
      views.putBlock(frieren, "ko", 3, "battle-record", payload);

      JsonNode block = bodyJson(getGuide(frieren, "1", "3", "ko")).get("blocks").get(0);

      assertThat(block.get("view")).isEqualTo(JSON.readTree(payload).get("view"));
    }

    @Test
    @DisplayName("케이스 20 — GET 반복은 동일 응답이다(부수효과 행만 이벤트로 쌓인다)")
    void repeatedGetsAreIdempotent() {
      views.putMeta(frieren, 5);
      views.putSimpleBlock(frieren, "ko", 5, "episode-summary");

      String first = bodyOf(getGuide(frieren, "1", "5", "ko", session.accessToken()));
      String second = bodyOf(getGuide(frieren, "1", "5", "ko", session.accessToken()));
      String third = bodyOf(getGuide(frieren, "1", "5", "ko", session.accessToken()));

      assertThat(second).isEqualTo(first);
      assertThat(third).isEqualTo(first);
      assertThat(history.recentViewRows(userId)).hasSize(3); // 누적 이벤트 로그(ARCH-FDH-28 §4)
    }
  }

  @Nested
  @DisplayName("요청 검증 — 400 invalid-request")
  class Validation {

    @Test
    @DisplayName("케이스 3 — 파라미터 형식 위반은 고정 문구 400이다")
    void rejectsMalformedParameters() {
      for (MvcTestResult result :
          List.of(
              getGuide(frieren, "0", "1", "ko"),
              getGuide(frieren, "1", "abc", "ko"),
              getGuide(-1, "1", "1", "ko"))) {
        assertThat(result)
            .hasStatus(HttpStatus.BAD_REQUEST)
            .hasContentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON)
            .bodyJson()
            .extractingPath("$.type")
            .isEqualTo("invalid-request");
      }
    }

    @Test
    @DisplayName("케이스 4 — lang 누락·미지원 값은 400이다(암묵 기본값 없음)")
    void rejectsMissingOrUnsupportedLang() {
      for (MvcTestResult result :
          List.of(getGuide(frieren, "1", "1", null), getGuide(frieren, "1", "1", "jp"))) {
        assertThat(result)
            .hasStatus(HttpStatus.BAD_REQUEST)
            .bodyJson()
            .extractingPath("$.type")
            .isEqualTo("invalid-request");
      }
    }
  }

  @Nested
  @DisplayName("404 마스킹 — 작품·회차 두 값 AND")
  class NotFoundMasking {

    @Test
    @DisplayName("케이스 5~8 · 9 — 다섯 사유의 응답이 바이트까지 동일하다(마스킹 오라클 부재)")
    void masksAllFiveReasonsIdentically() {
      views.putMeta(frieren, 24);
      views.putSimpleBlock(frieren, "ko", 1, "episode-summary");

      // 사유 ① 작품 부재
      MvcTestResult animeMissing = getGuide(history.unknownAnimeId(), "1", "1", "ko");
      // 사유 ② anime closed
      setPublishStatus("anime", frieren, "closed");
      MvcTestResult animeClosed = getGuide(frieren, "1", "1", "ko");
      setPublishStatus("anime", frieren, "opened");
      // 사유 ③ episode closed
      long episodeId = history.episodeId(frieren, 1, 1);
      jdbcTemplate.update("update episode set publish_status = 'closed' where id = ?", episodeId);
      MvcTestResult episodeClosed = getGuide(frieren, "1", "1", "ko");
      jdbcTemplate.update("update episode set publish_status = 'opened' where id = ?", episodeId);
      // 사유 ④ 회차 축 부재
      MvcTestResult episodeMissing = getGuide(frieren, "9", "99", "ko");
      // 사유 ⑤ 게시 이력 전무 — konosuba에는 메타 아이템이 없다
      MvcTestResult neverPublished = getGuide(konosuba, "1", "1", "ko");

      // ① 같은 URI에서 사유만 다른 두 응답(② anime closed · ③ episode closed)은 바이트까지
      //    동일하다 — 사유가 응답으로 새는 물리적 가능성 자체가 없다(FR-11 · C-1).
      assertThat(bodyOf(episodeClosed)).isEqualTo(bodyOf(animeClosed));

      // ② URI가 다른 사유끼리는 instance(요청 경로 echo — 클라이언트가 이미 아는 값)만 다르고
      //    상태·type·title·detail이 전부 동일하다.
      List<MvcTestResult> all =
          List.of(animeMissing, animeClosed, episodeClosed, episodeMissing, neverPublished);
      String reference = withoutInstance(bodyOf(animeMissing));
      for (MvcTestResult result : all) {
        assertThat(result)
            .hasStatus(HttpStatus.NOT_FOUND)
            .hasContentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON);
        assertThat(withoutInstance(bodyOf(result))).isEqualTo(reference);
      }
      assertThat(reference).contains("guide-not-found");
    }

    /** {@code instance}는 요청 URI의 echo다 — 사유 정보가 아니라 비교에서 걷는다. */
    private String withoutInstance(String problemBody) {
      var node = (tools.jackson.databind.node.ObjectNode) JSON.readTree(problemBody);
      node.remove("instance");
      return node.toString();
    }
  }

  @Nested
  @DisplayName("게이팅 무판정 (C-1 연결)")
  class NoGatingJudgement {

    @Test
    @DisplayName("케이스 10 — 진행도 3화 사용자가 10화를 조회해도 blocks 전량이 내려간다")
    void progressNeverAffectsResponse() {
      history.progressEvent(userId, frieren, 1, 3, java.time.Instant.parse("2026-07-20T00:00:00Z"));
      views.putMeta(frieren, 24);
      views.putSimpleBlock(frieren, "ko", 10, "episode-summary");
      views.putSimpleBlock(frieren, "ko", 10, "clue-board");

      JsonNode body = bodyJson(getGuide(frieren, "1", "10", "ko", session.accessToken()));

      assertThat(body.get("blocks")).hasSize(2); // 필터 없음 — 진행도가 응답에 영향 0
    }

    @Test
    @DisplayName("케이스 11 — 요청 N 그대로 조회한다(변조·보정 없음)")
    void queriesRequestedBoundaryAsIs() {
      views.putMeta(frieren, 24);
      views.putSimpleBlock(frieren, "ko", 7, "episode-summary"); // N=7에만 게시본
      views.putSimpleBlock(frieren, "ko", 6, "world-memo"); // 인접 N의 다른 내용

      JsonNode body = bodyJson(getGuide(frieren, "1", "7", "ko"));

      assertThat(body.get("blocks")).hasSize(1);
      assertThat(body.get("blocks").get(0).get("type").asString()).isEqualTo("episode-summary");
      assertThat(body.get("blocks").get(0).get("view").get("marker").asString())
          .isEqualTo("episode-summary-ko-7");
    }
  }

  @Nested
  @DisplayName("준비 중 — 폴백 금지")
  class NotReady {

    @Test
    @DisplayName("케이스 12 — 실존 회차의 게시본 0건은 200 + 빈 blocks다")
    void emptyBlocksForUnpublishedEpisode() {
      views.putMeta(frieren, 24);

      MvcTestResult result = getGuide(frieren, "1", "5", "ko");

      assertThat(result).hasStatus(HttpStatus.OK);
      assertThat(bodyJson(result).get("blocks")).isEmpty();
    }

    @Test
    @DisplayName("케이스 13 — ceiling 초과 실존 회차도 200 + 빈 blocks다(404 아님)")
    void beyondCeilingIsStillOk() {
      views.putMeta(frieren, 5);

      MvcTestResult result = getGuide(frieren, "1", "7", "ko");

      assertThat(result).hasStatus(HttpStatus.OK);
      assertThat(bodyJson(result).get("blocks")).isEmpty();
    }

    @Test
    @DisplayName("케이스 14 — 언어 독립: ko만 게시돼도 en 조회는 폴백 없이 빈 blocks다")
    void noLanguageFallback() {
      views.putMeta(frieren, 3);
      views.putSimpleBlock(frieren, "ko", 3, "episode-summary");

      JsonNode body = bodyJson(getGuide(frieren, "1", "3", "en"));

      assertThat(body.get("blocks")).isEmpty(); // ko로 폴백하지 않는다
      assertThat(body.get("anime").get("title").asString()).isEqualTo("장송의 프리렌-en");
    }
  }

  @Nested
  @DisplayName("prev/next · 축 변환")
  class EpisodeAxis {

    @Test
    @DisplayName("케이스 18 — 시즌 크로스·경계 null·미게시 non-null")
    void pagerLinksFollowAxisOnly() {
      views.putMeta(frieren, 1); // 게시는 1화까지뿐 — prev/next는 게시와 무관해야 한다

      JsonNode lastOfSeason1 = bodyJson(getGuide(frieren, "1", "12", "ko")).get("episode");
      assertThat(lastOfSeason1.get("next").get("seasonNumber").asInt()).isEqualTo(2);
      assertThat(lastOfSeason1.get("next").get("episodeNumber").asInt()).isEqualTo(1);

      JsonNode firstEpisode = bodyJson(getGuide(frieren, "1", "1", "ko")).get("episode");
      assertThat(firstEpisode.get("prev").isNull()).isTrue();

      JsonNode lastEpisode = bodyJson(getGuide(frieren, "2", "12", "ko")).get("episode");
      assertThat(lastEpisode.get("next").isNull()).isTrue();
      assertThat(lastEpisode.get("prev").isNull()).isFalse(); // 미게시 회차도 non-null(D-40)
    }

    @Test
    @DisplayName("cleanup 케이스 4 — 시즌 좌표가 저장값대로 해소된다(season 조인 존치)")
    void seasonCoordinateResolvesToItsOwnAbsoluteNumber() {
      views.putMeta(frieren, 24);
      views.putSimpleBlock(frieren, "ko", 17, "episode-summary"); // S2E5 = 12 + 5

      // 같은 회차 번호라도 시즌이 다르면 다른 통산 N이다 — 시즌 공개 열을 걷어내며 join season s까지
      // 함께 지우면 이 구분이 무너진다(SPEC-FDH-146-season-axis-cleanup 실측 8).
      assertThat(bodyJson(getGuide(frieren, "2", "5", "ko")).get("blocks")).hasSize(1);
      assertThat(bodyJson(getGuide(frieren, "1", "5", "ko")).get("blocks")).isEmpty();
    }

    @Test
    @DisplayName("케이스 19 — 튜플↔통산 N 왕복이 일치한다")
    void tupleAbsoluteRoundTrip() {
      views.putMeta(frieren, 17); // 통산 17 — (2,5)의 통산값
      views.putSimpleBlock(frieren, "ko", 17, "episode-summary");

      JsonNode body = bodyJson(getGuide(frieren, "2", "5", "ko"));

      // (2,5) → 17 (뷰 적중) → (2,5) (ceiling 역변환) — 왕복 일치.
      assertThat(body.get("blocks")).hasSize(1);
      assertThat(body.get("publishedCeiling").get("seasonNumber").asInt()).isEqualTo(2);
      assertThat(body.get("publishedCeiling").get("episodeNumber").asInt()).isEqualTo(5);
    }
  }

  @Nested
  @DisplayName("공개 축 — 작품·회차 두 축 독립 (SPEC-FDH-146-season-axis-cleanup)")
  class PublishAxes {

    @Test
    @DisplayName("cleanup 케이스 5 — 작품을 닫았다 열어도 회차 값은 그대로다(비전파)")
    void reopeningAnimeDoesNotRestoreClosedEpisode() {
      views.putMeta(frieren, 24);
      views.putSimpleBlock(frieren, "ko", 7, "episode-summary");
      views.putSimpleBlock(frieren, "ko", 8, "episode-summary");
      long closedEpisode = history.episodeId(frieren, 1, 7);
      jdbcTemplate.update(
          "update episode set publish_status = 'closed' where id = ?", closedEpisode);

      assertThat(getGuide(frieren, "1", "7", "ko")).hasStatus(HttpStatus.NOT_FOUND);
      assertThat(getGuide(frieren, "1", "8", "ko")).hasStatus(HttpStatus.OK);

      // 작품을 닫으면 열려 있는 회차까지 가려지고,
      setPublishStatus("anime", frieren, "closed");
      assertThat(getGuide(frieren, "1", "8", "ko")).hasStatus(HttpStatus.NOT_FOUND);
      // 다시 열면 닫기 전 노출이 그대로 복귀한다 — 7화는 여전히 안 보인다(SC-6 후반부).
      setPublishStatus("anime", frieren, "opened");

      assertThat(
              jdbcTemplate.queryForObject(
                  "select publish_status from episode where id = ?", String.class, closedEpisode))
          .isEqualTo("closed");
      assertThat(getGuide(frieren, "1", "7", "ko")).hasStatus(HttpStatus.NOT_FOUND);
      assertThat(getGuide(frieren, "1", "8", "ko")).hasStatus(HttpStatus.OK);
    }
  }
}
