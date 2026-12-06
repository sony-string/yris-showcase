package com.yris.admin.cowatch.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.yris.admin.common.exception.ErrorCode;
import com.yris.admin.cowatch.exception.CoupangPlayRejectReason;
import com.yris.admin.cowatch.exception.CowatchException;
import com.yris.admin.crossdb.cowatch.entity.Provider;
import com.yris.admin.crossdb.cowatch.entity.TitleKind;
import java.util.stream.IntStream;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

/**
 * 쿠팡플레이 올리기 본문 검사(cowatch-extension#66, 어드민 확장 규약 4 {@code coupangPlayCollectedTitle}) — 위반은 전부 400
 * {@code invalid-request}이고 {@code detail}에 값을 싣지 않는다(NFR-3).
 */
class CoupangPlayUploadValidatorTest {

  private static final JsonNodeFactory JSON = JsonNodeFactory.instance;
  private static final String MARKER = "회옥표지ZQX";

  /** 주술회전 작품·S2 1화(11-17 실측 값). */
  private static final String TITLE = "84b84af0-277f-4e7f-b936-11c5825c005d";

  private static final String VIDEO = "21d1ec6a-7c50-402e-acda-8bf722bf65af";
  private static final String VIDEO_2 = "21d1ec6a-7c50-402e-acda-8bf722bf65b0";
  private static final String OTHER_TITLE = "602b74d4-3bd4-4dc0-a2e0-853eeb856762";

  @Nested
  @DisplayName("작품·회차 모양")
  class Shape {

    @Test
    @DisplayName("시즌·화·제목·길이를 읽고, 길이는 구간 없이 미디어가 된다")
    void parsesEpisode() {
      CollectedCoupangPlay.Episode episode =
          onlyEpisode(episode(VIDEO, 2, 1).put("title", "어둠의 뒤").put("runtimeSec", 1440));
      assertThat(episode.videoId()).isEqualTo(VIDEO);
      assertThat(episode.season()).isEqualTo(2);
      assertThat(episode.number()).isEqualTo(1);
      assertThat(episode.title()).isEqualTo("어둠의 뒤");
      assertThat(episode.runtimeSec()).isEqualTo(1440);
      assertThat(episode.media().runtimeSec()).isEqualTo(1440);
      assertThat(episode.media().opening()).isNull();
      assertThat(episode.media().recap()).isNull();
    }

    @Test
    @DisplayName("작품이 가진 순서 그대로 끼우기 목록이 된다 — 판 칸은 없고, 시작 회차는 선택이다")
    void keepsOrderAndStart() {
      ObjectNode title = title(TITLE);
      ((ArrayNode) title.get("episodes")).add(episode(VIDEO_2, 1, 2));
      ObjectNode item = item(title);
      item.put("startCowatchEpisodeId", 17);
      CoupangPlayUploadValidator.TitleUpload upload =
          CoupangPlayUploadValidator.titles(JSON.arrayNode().add(item)).getFirst();
      assertThat(upload.collected().videoIds()).containsExactly(VIDEO, VIDEO_2);
      assertThat(upload.startCowatchEpisodeId()).isEqualTo(17L);
      assertThat(upload.collected().merged().provider()).isEqualTo(Provider.COUPANG_PLAY);
    }

    @Test
    @DisplayName("runtimeSec null은 null, 0·86401·문자열은 400 / season 1001·number -1·없음은 400")
    void ranges() {
      assertThat(onlyEpisode(episode(VIDEO, 1, 1).putNull("runtimeSec")).runtimeSec()).isNull();
      assertRejected(() -> onlyEpisode(episode(VIDEO, 1, 1).put("runtimeSec", 0)));
      assertRejected(() -> onlyEpisode(episode(VIDEO, 1, 1).put("runtimeSec", 86_401)));
      assertRejected(() -> onlyEpisode(episode(VIDEO, 1, 1).put("runtimeSec", "1440")));
      assertRejected(() -> onlyEpisode(episode(VIDEO, 1_001, 1)));
      assertRejected(() -> onlyEpisode(episode(VIDEO, 1, -1)));
      ObjectNode noSeason = episode(VIDEO, 1, 1);
      noSeason.remove("season");
      assertRejected(() -> onlyEpisode(noSeason));
    }

    @Test
    @DisplayName("제목은 1~500자 문자열 또는 null — 빈 문자열·숫자는 400")
    void titleText() {
      assertThat(onlyEpisode(episode(VIDEO, 1, 1).putNull("title")).title()).isNull();
      assertRejected(() -> onlyEpisode(episode(VIDEO, 1, 1).put("title", "")));
      assertRejected(() -> onlyEpisode(episode(VIDEO, 1, 1).put("title", 3)));
      assertRejected(() -> onlyEpisode(episode(VIDEO, 1, 1).put("title", "가".repeat(501))));
    }
  }

  @Nested
  @DisplayName("코드 형식")
  class Codes {

    @Test
    @DisplayName("대문자·짧은 UUID·숫자·하이픈 없는 값은 400 · detail에 값 없음")
    void rejectsMalformedCodes() {
      assertRejected(() -> CoupangPlayUploadValidator.titles(titles(title(TITLE.toUpperCase()))));
      assertRejected(
          () -> CoupangPlayUploadValidator.titles(titles(title(TITLE.substring(0, 35)))));
      assertRejected(
          () -> CoupangPlayUploadValidator.titles(titles(title(TITLE.replace("-", "")))));
      ObjectNode numeric = title(TITLE);
      numeric.put("coupangPlayTitleId", 1336142);
      assertRejected(() -> CoupangPlayUploadValidator.titles(titles(numeric)));
      assertRejected(() -> onlyEpisode(episode(VIDEO.toUpperCase(), 1, 1)));
      assertRejected(() -> CoupangPlayUploadValidator.pathTitleId("P001336142"));
      assertRejected(() -> CoupangPlayUploadValidator.pathTitleId(TITLE.toUpperCase()));
      assertThat(CoupangPlayUploadValidator.pathTitleId(TITLE)).isEqualTo(TITLE);

      ObjectNode marked = title(TITLE + MARKER);
      assertThatThrownBy(() -> CoupangPlayUploadValidator.titles(titles(marked)))
          .isInstanceOfSatisfying(
              CowatchException.class,
              exception -> assertThat(exception.getMessage()).doesNotContain(MARKER));
    }

    @Test
    @DisplayName("같은 작품 두 번·한 작품 안 회차 두 번·작품 사이 회차 겹침은 400")
    void rejectsDuplicates() {
      assertRejected(() -> CoupangPlayUploadValidator.titles(titles(title(TITLE), title(TITLE))));
      ObjectNode twice = title(TITLE);
      ((ArrayNode) twice.get("episodes")).add(episode(VIDEO, 1, 2));
      assertRejected(() -> CoupangPlayUploadValidator.titles(titles(twice)));
      assertRejected(
          () -> CoupangPlayUploadValidator.titles(titles(title(TITLE), title(OTHER_TITLE))));
    }

    @Test
    @DisplayName("titles 0개·101개, 회차 합 5,001개는 400")
    void rejectsCounts() {
      assertRejected(() -> CoupangPlayUploadValidator.titles(JSON.arrayNode()));
      ArrayNode many = JSON.arrayNode();
      IntStream.range(0, 101)
          .forEach(
              index -> {
                ObjectNode title =
                    title(
                        "%08d-0000-4000-8000-000000000000".formatted(index),
                        "%08d".formatted(index));
                many.add(item(title));
              });
      assertRejected(() -> CoupangPlayUploadValidator.titles(many));

      ObjectNode big = JSON.objectNode();
      big.put("coupangPlayTitleId", TITLE);
      ArrayNode episodes = big.putArray("episodes");
      IntStream.range(0, 5_001)
          .forEach(
              index ->
                  episodes.add(
                      episode("%08x-0000-4000-8000-000000000000".formatted(index), 1, index)));
      assertRejected(() -> CoupangPlayUploadValidator.refreshCollected(JSON.arrayNode().add(big)));
    }
  }

  @Nested
  @DisplayName("실패 보고·직접 넣기")
  class FailureAndLink {

    @Test
    @DisplayName("실패 보고 — 네 코드만, NOT_FOUND는 input-rejected에만, 작품은 timeout 아니면 필수")
    void refreshFailure() {
      CoupangPlayUploadValidator.RefreshFailure rejected =
          CoupangPlayUploadValidator.refreshFailure(
              ErrorCode.COUPANG_PLAY_INPUT_REJECTED.getSlug(), "NOT_FOUND", JSON.stringNode(TITLE));
      assertThat(rejected.reason()).isEqualTo(CoupangPlayRejectReason.NOT_FOUND);
      assertThat(rejected.message())
          .isEqualTo("reported by admin extension: coupang-play-input-rejected NOT_FOUND");

      assertThat(
              CoupangPlayUploadValidator.refreshFailure(
                      ErrorCode.COLLECT_TIMEOUT.getSlug(), null, null)
                  .coupangPlayTitleId())
          .isNull();
      assertThat(
              CoupangPlayUploadValidator.refreshFailure(
                      "coupang-play-unavailable", null, JSON.stringNode(TITLE))
                  .coupangPlayTitleId())
          .isEqualTo(TITLE);

      assertRejected(
          () ->
              CoupangPlayUploadValidator.refreshFailure(
                  "tving-unavailable", null, JSON.stringNode(TITLE)));
      assertRejected(
          () ->
              CoupangPlayUploadValidator.refreshFailure(
                  "coupang-play-input-rejected", null, JSON.stringNode(TITLE)));
      assertRejected(
          () ->
              CoupangPlayUploadValidator.refreshFailure(
                  "coupang-play-changed", "NOT_FOUND", JSON.stringNode(TITLE)));
      assertRejected(
          () -> CoupangPlayUploadValidator.refreshFailure("coupang-play-changed", null, null));
    }

    @Test
    @DisplayName("직접 넣기 — 회차 UUID 필수, 소속 작품은 null 가능, 길이 범위는 회차와 같다")
    void link() {
      CoupangPlayUploadValidator.LinkUpload upload =
          CoupangPlayUploadValidator.link(
              JSON.stringNode(VIDEO), JSON.nullNode(), JSON.numberNode(1440));
      assertThat(upload.videoId()).isEqualTo(VIDEO);
      assertThat(upload.ownerCoupangPlayTitleId()).isNull();
      assertThat(upload.runtimeSec()).isEqualTo(1440);
      assertThat(
              CoupangPlayUploadValidator.link(JSON.stringNode(VIDEO), JSON.stringNode(TITLE), null)
                  .ownerCoupangPlayTitleId())
          .isEqualTo(TITLE);

      assertRejected(() -> CoupangPlayUploadValidator.link(null, null, null));
      assertRejected(
          () -> CoupangPlayUploadValidator.link(JSON.stringNode("E003278306"), null, null));
      assertRejected(
          () ->
              CoupangPlayUploadValidator.link(
                  JSON.stringNode(VIDEO), JSON.stringNode("P001336142"), null));
      assertRejected(
          () -> CoupangPlayUploadValidator.link(JSON.stringNode(VIDEO), null, JSON.numberNode(0)));
    }

    @Test
    @DisplayName("직접 넣기 작품 종류별 — 영화는 owner = videoId만(null·다른 UUID 400), TV는 지금 규칙 그대로(계약서 §14)")
    void linkKindShape() {
      CoupangPlayUploadValidator.LinkUpload movie =
          CoupangPlayUploadValidator.link(
              JSON.stringNode(TITLE), JSON.stringNode(TITLE), JSON.numberNode(5100));
      assertThat(movie.requireKindShape(TitleKind.MOVIE)).isSameAs(movie);

      assertRejected(
          () ->
              CoupangPlayUploadValidator.link(JSON.stringNode(TITLE), JSON.nullNode(), null)
                  .requireKindShape(TitleKind.MOVIE));
      assertRejected(
          () ->
              CoupangPlayUploadValidator.link(
                      JSON.stringNode(TITLE), JSON.stringNode(OTHER_TITLE), null)
                  .requireKindShape(TitleKind.MOVIE));

      CoupangPlayUploadValidator.LinkUpload ownerless =
          CoupangPlayUploadValidator.link(JSON.stringNode(VIDEO), JSON.nullNode(), null);
      assertThat(ownerless.requireKindShape(TitleKind.TV)).isSameAs(ownerless);
      CoupangPlayUploadValidator.LinkUpload owned =
          CoupangPlayUploadValidator.link(JSON.stringNode(VIDEO), JSON.stringNode(TITLE), null);
      assertThat(owned.requireKindShape(TitleKind.TV)).isSameAs(owned);
    }
  }

  // ─────────────────────────── 재료 ───────────────────────────

  private static ObjectNode episode(String videoId, int season, int number) {
    ObjectNode episode = JSON.objectNode();
    episode.put("videoId", videoId);
    episode.put("season", season);
    episode.put("number", number);
    return episode;
  }

  private static ObjectNode title(String coupangPlayTitleId) {
    return title(coupangPlayTitleId, null);
  }

  /**
   * @param videoPrefix 회차 UUID 앞 여덟 자리 — 작품마다 달라야 겹침 검사에 걸리지 않는다. null이면 {@link #VIDEO}
   */
  private static ObjectNode title(String coupangPlayTitleId, String videoPrefix) {
    ObjectNode title = JSON.objectNode();
    title.put("coupangPlayTitleId", coupangPlayTitleId);
    title.putNull("title");
    String video = videoPrefix == null ? VIDEO : videoPrefix + VIDEO.substring(8);
    title.putArray("episodes").add(episode(video, 1, 1));
    return title;
  }

  private static ObjectNode item(ObjectNode collected) {
    ObjectNode item = JSON.objectNode();
    item.set("collected", collected);
    return item;
  }

  private static ArrayNode titles(ObjectNode... collected) {
    ArrayNode array = JSON.arrayNode();
    for (ObjectNode title : collected) {
      array.add(item(title));
    }
    return array;
  }

  private static CollectedCoupangPlay.Episode onlyEpisode(ObjectNode episode) {
    ObjectNode title = JSON.objectNode();
    title.put("coupangPlayTitleId", TITLE);
    title.putArray("episodes").add(episode);
    return CoupangPlayUploadValidator.refreshCollected(JSON.arrayNode().add(title))
        .getFirst()
        .episodes()
        .getFirst();
  }

  private static void assertRejected(ThrowingCallable call) {
    assertThatThrownBy(call)
        .isInstanceOfSatisfying(
            CowatchException.class,
            exception -> assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.INVALID_REQUEST));
  }
}
