package com.yris.admin.cowatch.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.yris.admin.common.exception.ErrorCode;
import com.yris.admin.cowatch.exception.CowatchException;
import com.yris.admin.cowatch.exception.TvingRejectReason;
import com.yris.admin.crossdb.cowatch.entity.CowatchEpisodeLink.Span;
import com.yris.admin.crossdb.cowatch.entity.TitleKind;
import com.yris.admin.crossdb.cowatch.entity.TvingVersion;
import java.util.stream.IntStream;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

/**
 * TVING 올리기 본문 검사(SPEC-FDH-409-admin §3.2) — 위반은 전부 400 {@code invalid-request}이고 {@code detail}에
 * 값을 싣지 않는다 (NFR-3). 케이스 A6·A14·A17·A18, 영화 직접 넣기 A55·A56·A60.
 */
class TvingUploadValidatorTest {

  private static final JsonNodeFactory JSON = JsonNodeFactory.instance;
  private static final String MARKER = "회옥표지ZQX";

  @Nested
  @DisplayName("구간·길이")
  class Spans {

    @Test
    @DisplayName("A6 — openingSec [5,5]는 두 칸 null로, [11,0]·[-1,3]·[0,86401]·[1,2,3]·소수는 400")
    void emptySpanBecomesNull() {
      CollectedTving.Episode five =
          onlyEpisode(episode("E004100001").set("openingSec", span(5, 5)));
      assertThat(five.opening()).isNull();
      assertThat(five.media().opening()).isNull();

      CollectedTving.Episode first =
          onlyEpisode(
              episode("E003278306")
                  .put("runtimeSec", 1446)
                  .set("openingSec", span(0, 11))
                  .set("recapSec", span(0, 0)));
      assertThat(first.opening()).isEqualTo(new Span(0, 11));
      assertThat(first.recap()).as("0~0은 저장 전에 비움").isNull();
      assertThat(first.runtimeSec()).isEqualTo(1446);

      assertRejected(() -> onlyEpisode(episode("E004100001").set("openingSec", span(11, 0))));
      assertRejected(() -> onlyEpisode(episode("E004100001").set("openingSec", span(-1, 3))));
      assertRejected(() -> onlyEpisode(episode("E004100001").set("openingSec", span(0, 86_401))));
      ArrayNode three = JSON.arrayNode().add(1).add(2).add(3);
      assertRejected(() -> onlyEpisode(episode("E004100001").set("openingSec", three)));
      ArrayNode decimal = JSON.arrayNode().add(0.5).add(3);
      assertRejected(() -> onlyEpisode(episode("E004100001").set("recapSec", decimal)));
    }

    @Test
    @DisplayName("A7 — runtimeSec null은 null, 0·86401·문자열은 400")
    void runtimeRange() {
      assertThat(onlyEpisode(episode("E004100001").putNull("runtimeSec")).runtimeSec()).isNull();
      assertRejected(() -> onlyEpisode(episode("E004100001").put("runtimeSec", 0)));
      assertRejected(() -> onlyEpisode(episode("E004100001").put("runtimeSec", 86_401)));
      assertRejected(() -> onlyEpisode(episode("E004100001").put("runtimeSec", "1440")));
    }
  }

  @Nested
  @DisplayName("코드 형식")
  class Codes {

    @Test
    @DisplayName(
        "A17 — tvingTitleId P00133614·p001336142·숫자, videoId E00327830, bundleCode T1, 경로 P1은 400·detail에 값 없음")
    void rejectsMalformedCodes() {
      assertRejected(() -> TvingUploadValidator.titles(titles(title("P00133614"))));
      assertRejected(() -> TvingUploadValidator.titles(titles(title("p001336142"))));
      ObjectNode numeric = title("P001336142");
      ((ObjectNode) numeric.get("collected")).put("tvingTitleId", 1_336_142);
      assertRejected(() -> TvingUploadValidator.titles(titles(numeric)));
      assertRejected(
          () -> TvingUploadValidator.titles(titles(title("P001336142", episode("E00327830")))));
      ObjectNode bundle = title("P001336142");
      ((ObjectNode) bundle.get("collected")).put("bundleCode", "T1");
      assertRejected(() -> TvingUploadValidator.titles(titles(bundle)));
      assertRejected(() -> TvingUploadValidator.pathTitleId("P1"));

      assertThat(TvingUploadValidator.pathTitleId("P001743574")).isEqualTo("P001743574");
    }

    @Test
    @DisplayName("§3.2 — 제목·회차 제목은 1~500자 또는 null, 빈 문자열·501자는 400(값은 detail에 없다)")
    void titleLength() {
      ObjectNode empty = title("P001336142");
      ((ObjectNode) empty.get("collected")).put("title", "");
      assertRejected(() -> TvingUploadValidator.titles(titles(empty)));
      ObjectNode tooLong = title("P001336142");
      ((ObjectNode) tooLong.get("collected")).put("title", MARKER + "가".repeat(500));
      assertRejected(() -> TvingUploadValidator.titles(titles(tooLong)));
    }
  }

  @Nested
  @DisplayName("작품 목록")
  class Titles {

    @Test
    @DisplayName("A14 — titles[0] SUB, titles[1] DUB면 400")
    void rejectsMixedVersions() {
      ObjectNode dub = title("P001743574", episode("E004200001"));
      dub.put("version", "DUB");
      assertRejected(
          () ->
              TvingUploadValidator.titles(titles(title("P001733984", episode("E004100001")), dub)));
    }

    @Test
    @DisplayName("A18 — 같은 작품 두 번·작품 사이 videoId 겹침·회차 합 5,001·titles 0개·101개·version 없음은 400")
    void rejectsOverlapsAndCounts() {
      assertRejected(
          () ->
              TvingUploadValidator.titles(
                  titles(
                      title("P001733984", episode("E004100001")),
                      title("P001733984", episode("E004100002")))));
      assertRejected(
          () ->
              TvingUploadValidator.titles(
                  titles(
                      title("P001733984", episode("E004100001")),
                      title("P001743574", episode("E004100001")))));
      assertRejected(
          () ->
              TvingUploadValidator.titles(
                  titles(
                      title("P001733984", episodes(1, 2_500)),
                      title("P001743574", episodes(2_501, 5_001)))));
      assertRejected(() -> TvingUploadValidator.titles(JSON.arrayNode()));
      ArrayNode many = JSON.arrayNode();
      IntStream.rangeClosed(1, 101)
          .forEach(n -> many.add(title("P%09d".formatted(n), episode("E%09d".formatted(n)))));
      assertRejected(() -> TvingUploadValidator.titles(many));
      ObjectNode noVersion = title("P001733984");
      noVersion.remove("version");
      assertRejected(() -> TvingUploadValidator.titles(titles(noVersion)));
      ObjectNode zeroStart = title("P001733984");
      zeroStart.put("startCowatchEpisodeId", 0);
      assertRejected(() -> TvingUploadValidator.titles(titles(zeroStart)));
    }

    @Test
    @DisplayName("§3.2 — 회차 합 5,000은 받고, 요청 순서·판·시작 회차를 그대로 돌려준다")
    void acceptsBoundary() {
      ObjectNode start = title("P001733984", episodes(1, 2_500));
      start.put("startCowatchEpisodeId", 4152);
      var parsed =
          TvingUploadValidator.titles(titles(start, title("P001743574", episodes(2_501, 5_000))));

      assertThat(parsed).hasSize(2);
      assertThat(parsed.get(0).collected().tvingTitleId()).isEqualTo("P001733984");
      assertThat(parsed.get(0).startCowatchEpisodeId()).isEqualTo(4152L);
      assertThat(parsed.get(1).startCowatchEpisodeId()).isNull();
      assertThat(parsed.get(1).version()).isEqualTo(TvingVersion.SUB);
    }

    @Test
    @DisplayName("T4 — collected 0개·101개·같은 작품 두 번은 400")
    void refreshList() {
      assertRejected(() -> TvingUploadValidator.refreshCollected(JSON.arrayNode()));
      ArrayNode twice =
          JSON.arrayNode()
              .add(collected("P001733984", episode("E004100001")))
              .add(collected("P001733984", episode("E004100002")));
      assertRejected(() -> TvingUploadValidator.refreshCollected(twice));
    }
  }

  @Nested
  @DisplayName("직접 넣기 — 작품 종류별")
  class LinkShape {

    @Test
    @DisplayName(
        "A55 — 영화: M000369589·짧은 옛 코드 M38433(owner 같은 코드)·SUB·DUB는 받고, E 코드·M·10자리 M·owner 다른 M·owner"
            + " null·owner P·version 없음·RAW·숫자는 400")
    void movieRules() {
      TvingUploadValidator.LinkUpload movie =
          link("M000369589", "M000369589", "SUB").requireKindShape(TitleKind.MOVIE);
      assertThat(movie.videoId()).isEqualTo("M000369589");
      assertThat(movie.version()).isEqualTo(TvingVersion.SUB);
      assertThat(
              link("M000369589", "M000369589", "DUB").requireKindShape(TitleKind.MOVIE).version())
          .isEqualTo(TvingVersion.DUB);
      assertThat(link("M38433", "M38433", "SUB").requireKindShape(TitleKind.MOVIE).videoId())
          .isEqualTo("M38433");

      assertRejected(
          () -> link("E004200018", "M000369589", "SUB").requireKindShape(TitleKind.MOVIE));
      assertRejected(() -> link("M", "M", "SUB"));
      assertRejected(() -> link("M0003695890", "M0003695890", "SUB"));
      assertRejected(
          () -> link("M000369589", "M000369590", "SUB").requireKindShape(TitleKind.MOVIE));
      assertRejected(() -> link("M000369589", null, "SUB").requireKindShape(TitleKind.MOVIE));
      assertRejected(
          () -> link("M000369589", "P000369589", "SUB").requireKindShape(TitleKind.MOVIE));
      assertRejected(
          () -> link("M000369589", "M000369589", null).requireKindShape(TitleKind.MOVIE));
      assertRejected(() -> link("M000369589", "M000369589", "RAW"));
      assertRejected(
          () ->
              TvingUploadValidator.link(
                  JSON.stringNode("M000369589"),
                  JSON.stringNode("M000369589"),
                  JSON.nullNode(),
                  JSON.nullNode(),
                  JSON.nullNode(),
                  JSON.numberNode(1)));
    }

    @Test
    @DisplayName(
        "A56 — TV: E 코드·owner P 또는 null·version null(키 없음·JSON null)은 받고, M 코드·owner M·version SUB는 400."
            + " 짧은 M1도 TV에선 400, 모양 검사는 m·X 코드를 거른다")
    void tvRules() {
      assertThat(
              link("E004200018", "P001743574", null)
                  .requireKindShape(TitleKind.TV)
                  .ownerTvingTitleId())
          .isEqualTo("P001743574");
      assertThat(link("E004200018", null, null).requireKindShape(TitleKind.TV).version()).isNull();
      assertThat(
              TvingUploadValidator.link(
                      JSON.stringNode("E004200018"),
                      JSON.nullNode(),
                      JSON.nullNode(),
                      JSON.nullNode(),
                      JSON.nullNode(),
                      JSON.nullNode())
                  .version())
          .isNull();

      assertRejected(() -> link("M000369589", "P001743574", null).requireKindShape(TitleKind.TV));
      assertRejected(() -> link("E004200018", "M000369589", null).requireKindShape(TitleKind.TV));
      assertRejected(() -> link("E004200018", "P001743574", "SUB").requireKindShape(TitleKind.TV));
      assertRejected(() -> link("m000369589", "m000369589", "SUB"));
      assertRejected(() -> link("M1", "M1", "SUB").requireKindShape(TitleKind.TV));
      assertRejected(() -> link("X000369589", null, null));
      assertRejected(() -> link("E004200018", "T100003269", null));
    }

    @Test
    @DisplayName("A60 — 떼기 경로는 P 9자리·M 1~9자리만 받고(M·10자리 M·p·E는 400), M 코드인지 가른다")
    void pathCodes() {
      assertThat(TvingUploadValidator.pathTitleId("M000369589")).isEqualTo("M000369589");
      assertThat(TvingUploadValidator.pathTitleId("M38433")).isEqualTo("M38433");
      assertThat(TvingUploadValidator.isMovieId("M000369589")).isTrue();
      assertThat(TvingUploadValidator.isMovieId("M38433")).isTrue();
      assertThat(TvingUploadValidator.isMovieId("P001743574")).isFalse();
      assertRejected(() -> TvingUploadValidator.pathTitleId("M"));
      assertRejected(() -> TvingUploadValidator.pathTitleId("M0003695890"));
      assertRejected(() -> TvingUploadValidator.pathTitleId("p001743574"));
      assertRejected(() -> TvingUploadValidator.pathTitleId("E004200018"));
    }

    /** T6 본문 모양 — 길이·구간은 비우고 코드·판만. {@code version}이 null이면 키 없음. */
    private TvingUploadValidator.LinkUpload link(String videoId, String owner, String version) {
      return TvingUploadValidator.link(
          JSON.stringNode(videoId),
          owner == null ? null : JSON.stringNode(owner),
          JSON.nullNode(),
          JSON.nullNode(),
          JSON.nullNode(),
          version == null ? null : JSON.stringNode(version));
    }
  }

  @Nested
  @DisplayName("실패 보고")
  class Failures {

    @Test
    @DisplayName("T5 — 코드·사유·작품 조합: NOT_FOUND만 사유, collect-timeout만 작품 생략")
    void reportShape() {
      var rejected =
          TvingUploadValidator.refreshFailure(
              "tving-input-rejected", "NOT_FOUND", JSON.stringNode("P001336142"));
      assertThat(rejected.reason()).isEqualTo(TvingRejectReason.NOT_FOUND);
      assertThat(rejected.message())
          .isEqualTo("reported by admin extension: tving-input-rejected NOT_FOUND");
      assertThat(TvingUploadValidator.refreshFailure("collect-timeout", null, null).tvingTitleId())
          .isNull();

      assertRejected(
          () -> TvingUploadValidator.refreshFailure("tving-input-rejected", null, code()));
      assertRejected(
          () -> TvingUploadValidator.refreshFailure("tving-input-rejected", "NOT_EPISODE", code()));
      assertRejected(
          () -> TvingUploadValidator.refreshFailure("tving-unavailable", "NOT_FOUND", code()));
      assertRejected(() -> TvingUploadValidator.refreshFailure("tving-unavailable", null, null));
      assertRejected(() -> TvingUploadValidator.refreshFailure("netflix-changed", null, code()));
    }

    private JsonNode code() {
      return JSON.stringNode("P001336142");
    }
  }

  // ─────────────────────────── 헬퍼 ───────────────────────────

  private static CollectedTving.Episode onlyEpisode(ObjectNode episode) {
    return TvingUploadValidator.titles(titles(title("P001733984", episode)))
        .getFirst()
        .collected()
        .episodes()
        .getFirst();
  }

  private static ArrayNode titles(ObjectNode... titles) {
    ArrayNode array = JSON.arrayNode();
    for (ObjectNode title : titles) {
      array.add(title);
    }
    return array;
  }

  private static ObjectNode title(String tvingTitleId, ObjectNode... episodes) {
    ObjectNode title = JSON.objectNode();
    title.set("collected", collected(tvingTitleId, episodes));
    title.put("version", "SUB");
    title.putNull("startCowatchEpisodeId");
    return title;
  }

  private static ObjectNode title(String tvingTitleId, ArrayNode episodes) {
    ObjectNode title = title(tvingTitleId);
    ((ObjectNode) title.get("collected")).set("episodes", episodes);
    return title;
  }

  private static ObjectNode collected(String tvingTitleId, ObjectNode... episodes) {
    ObjectNode collected = JSON.objectNode();
    collected.put("tvingTitleId", tvingTitleId);
    collected.put("bundleCode", "T100003269");
    collected.put("seasonNo", 2);
    collected.put("title", "주술회전 2기 : 회옥 · 옥절");
    ArrayNode list = collected.putArray("episodes");
    for (ObjectNode episode : episodes) {
      list.add(episode);
    }
    return collected;
  }

  private static ObjectNode episode(String videoId) {
    ObjectNode episode = JSON.objectNode();
    episode.put("videoId", videoId);
    episode.put("number", 1);
    episode.put("title", MARKER);
    episode.put("runtimeSec", 1436);
    episode.putNull("openingSec");
    episode.putNull("recapSec");
    return episode;
  }

  private static ArrayNode episodes(int from, int to) {
    ArrayNode list = JSON.arrayNode();
    IntStream.rangeClosed(from, to).forEach(n -> list.add(episode("E%09d".formatted(n))));
    return list;
  }

  private static ArrayNode span(int start, int end) {
    return JSON.arrayNode().add(start).add(end);
  }

  private static void assertRejected(ThrowingCallable call) {
    assertThatThrownBy(call)
        .isInstanceOfSatisfying(
            CowatchException.class,
            exception -> {
              assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.INVALID_REQUEST);
              assertThat(String.valueOf(exception.getMessage()))
                  .as("detail에 값을 싣지 않는다(NFR-3)")
                  .doesNotContain(MARKER)
                  .doesNotContain("P00133614")
                  .doesNotContain("E00327830");
            });
  }
}
