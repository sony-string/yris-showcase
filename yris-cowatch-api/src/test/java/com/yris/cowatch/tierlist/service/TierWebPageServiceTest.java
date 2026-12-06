package com.yris.cowatch.tierlist.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.sun.net.httpserver.HttpServer;
import com.yris.cowatch.common.asset.AssetProperties;
import com.yris.cowatch.common.asset.AssetUrlFactory;
import com.yris.cowatch.tierlist.dto.interdomain.result.TierOgImageResult;
import com.yris.cowatch.tierlist.repository.TierBoardRepository;
import com.yris.cowatch.tierlist.repository.TierBoardRepository.BoardRow;
import com.yris.cowatch.tierlist.repository.TierBoardRepository.PreviewRow;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import javax.imageio.ImageIO;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/**
 * 공유 미리보기 첫 HTML·그림 — SPEC-FDH-392-og-page 케이스 1~5·8~13. 저장소는 가짜이고, 앱 HTML 틀과 포스터는 테스트 HTTP 서버가 낸다.
 */
class TierWebPageServiceTest {

  static final String BOARD_ID = "t_" + "0".repeat(31) + "1";
  static final String WEB = "https://yris.live";

  /** 웹 index.html의 머리와 같은 칸 — 바꾸지 않는 칸·스크립트가 그대로 남는지 본다. */
  static final String TEMPLATE =
      """
      <!doctype html>
      <html lang="ko">
        <head>
          <meta charset="UTF-8" />
          <script>
            document.documentElement.classList.add('js')
          </script>
          <title>Yris(이리스) — 스포일러 없는 애니메이션 가이드</title>
          <meta name="description" content="사이트 설명" />
          <meta property="og:type" content="website" />
          <meta property="og:site_name" content="Yris" />
          <meta property="og:title" content="사이트 제목" />
          <meta property="og:description" content="사이트 설명" />
          <meta property="og:image" content="https://yris.live/og-image.jpg" />
          <meta property="og:image:width" content="1200" />
          <meta property="og:image:height" content="630" />
          <meta property="og:image:alt" content="기본 그림 설명" />
          <meta property="og:locale" content="ko_KR" />
          <meta name="twitter:card" content="summary_large_image" />
        </head>
        <body>
          <div id="root"></div>
          <script type="module" src="/assets/index-abc.js"></script>
        </body>
      </html>
      """;

  private final TierBoardRepository boards = mock(TierBoardRepository.class);
  private ExecutorService executor;
  private HttpServer server;
  private TierWebPageService service;

  @BeforeEach
  void start() throws IOException {
    executor = Executors.newCachedThreadPool();
    server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    server.setExecutor(executor);
    serve("/index.html", 200, TEMPLATE.getBytes(StandardCharsets.UTF_8));
    serve("/assets/posters/red.webp", 200, resource("poster-red.webp"));
    serve("/assets/posters/blue.jpg", 200, resource("poster-blue.jpg"));
    serve("/assets/posters/missing.jpg", 404, new byte[0]);
    server.createContext(
        "/assets/posters/slow.jpg",
        exchange -> {
          try {
            Thread.sleep(3_000);
          } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
          }
          exchange.close();
        });
    server.start();
    String local = "http://127.0.0.1:" + server.getAddress().getPort();
    service =
        new TierWebPageService(
            boards,
            new TierWebPageTemplate(
                HttpClient.newHttpClient(),
                URI.create(local + "/index.html"),
                Duration.ofMinutes(1)),
            new TierOgImageRenderer(),
            new AssetUrlFactory(new AssetProperties(local + "/assets")),
            new TierWebPageProperties(WEB + "/"));
  }

  @AfterEach
  void stop() {
    server.stop(0);
    executor.shutdownNow();
  }

  void serve(String path, int status, byte[] body) {
    server.createContext(
        path,
        exchange -> {
          exchange.sendResponseHeaders(status, body.length == 0 ? -1 : body.length);
          try (OutputStream out = exchange.getResponseBody()) {
            out.write(body);
          }
        });
  }

  static byte[] resource(String name) throws IOException {
    try (InputStream in = TierWebPageServiceTest.class.getResourceAsStream("/tierlist/" + name)) {
      return in.readAllBytes();
    }
  }

  /** 티어표 하나 — S 줄 포스터 키를 순서대로 준다. A 줄 작품은 그림에 들어가지 않는다. */
  void board(String title, String... sPosterKeys) {
    when(boards.findByUid(BOARD_ID))
        .thenReturn(
            Optional.of(
                new BoardRow(
                    1L,
                    BOARD_ID,
                    null,
                    UUID.randomUUID(),
                    title,
                    false,
                    false,
                    0,
                    0,
                    0,
                    0,
                    Instant.now(),
                    Instant.now())));
    List<PreviewRow> rows =
        new ArrayList<>(
            Arrays.stream(sPosterKeys).map(key -> new PreviewRow(1L, "S", key)).toList());
    rows.add(new PreviewRow(1L, "A", "posters/a-tier.jpg"));
    when(boards.previews(List.of(1L), TierOgImageRenderer.MAX_POSTERS)).thenReturn(rows);
  }

  static String meta(Document document, String key, String name) {
    return document.select("meta").stream()
        .filter(meta -> name.equals(meta.attr(key)))
        .findFirst()
        .orElseThrow()
        .attr("content");
  }

  static String currentImage(String title, String... posterKeys) {
    return WEB
        + "/event/tierlists/"
        + BOARD_ID
        + "/og/"
        + TierWebPageService.version(title, List.of(posterKeys))
        + ".png";
  }

  @Nested
  @DisplayName("첫 HTML")
  class Page {

    @Test
    @DisplayName("#1 share_lang이 없으면 한국어 머리이고, og:image는 판 주소이며 바꾸지 않는 칸·스크립트는 그대로다")
    void koreanHead() {
      board("가을 신작", "posters/red.webp", "posters/blue.jpg");

      String html = service.page(BOARD_ID, null);
      Document document = Jsoup.parse(html);

      assertThat(document.selectFirst("html").attr("lang")).isEqualTo("ko");
      assertThat(document.title()).isEqualTo("가을 신작 — 온라인 애니 티어표");
      assertThat(meta(document, "property", "og:title")).isEqualTo("가을 신작 — 온라인 애니 티어표");
      assertThat(meta(document, "name", "description")).startsWith("남이 만든 애니 티어표를 구경하고");
      assertThat(meta(document, "property", "og:description")).startsWith("남이 만든 애니 티어표를 구경하고");
      assertThat(meta(document, "property", "og:url"))
          .isEqualTo(WEB + "/event/tierlists/" + BOARD_ID);
      assertThat(meta(document, "property", "og:image"))
          .isEqualTo(currentImage("가을 신작", "posters/red.webp", "posters/blue.jpg"));
      assertThat(meta(document, "property", "og:image:alt")).isEqualTo("가을 신작 티어표의 S줄");
      assertThat(meta(document, "property", "og:locale")).isEqualTo("ko_KR");
      assertThat(document.select("meta[name=robots]")).hasSize(1);
      assertThat(document.selectFirst("meta[name=robots]").attr("content")).isEqualTo("noindex");
      assertThat(document.selectFirst("meta[name=robots]").hasAttr("data-yris-head")).isTrue();
      assertThat(meta(document, "property", "og:type")).isEqualTo("website");
      assertThat(meta(document, "property", "og:image:width")).isEqualTo("1200");
      assertThat(meta(document, "name", "twitter:card")).isEqualTo("summary_large_image");
      assertThat(document.getElementById("root")).isNotNull();
      assertThat(html)
          .contains("document.documentElement.classList.add('js')")
          .contains("<script type=\"module\" src=\"/assets/index-abc.js\"></script>");
    }

    @Test
    @DisplayName("#2 share_lang=en이면 영어 제목·설명, og:locale=en_US, <html lang=\"en\">이다")
    void englishHead() {
      board("Fall picks", "posters/red.webp");

      Document document = Jsoup.parse(service.page(BOARD_ID, "en"));

      assertThat(document.selectFirst("html").attr("lang")).isEqualTo("en");
      assertThat(meta(document, "property", "og:title"))
          .isEqualTo("Fall picks — Not My Anime Tier List");
      assertThat(meta(document, "property", "og:description"))
          .startsWith("Browse anime tier lists");
      assertThat(meta(document, "property", "og:image:alt")).isEqualTo("S tier of Fall picks");
      assertThat(meta(document, "property", "og:locale")).isEqualTo("en_US");
    }

    @Test
    @DisplayName("#3 모르는 share_lang은 한국어다")
    void unknownLanguageIsKorean() {
      board("가을 신작", "posters/red.webp");

      Document document = Jsoup.parse(service.page(BOARD_ID, "ja"));

      assertThat(meta(document, "property", "og:locale")).isEqualTo("ko_KR");
    }

    @Test
    @DisplayName("#4 없는 티어표·형식이 틀린 boardId는 404 tier-board-not-found다")
    void notFound() {
      when(boards.findByUid(BOARD_ID)).thenReturn(Optional.empty());

      assertThatThrownBy(() -> service.page(BOARD_ID, null))
          .isInstanceOfSatisfying(
              TierException.class,
              missing -> assertThat(missing.errorCode()).isEqualTo(TierErrorCode.BOARD_NOT_FOUND));
      assertThatThrownBy(() -> service.page("t_not-a-board", null))
          .isInstanceOfSatisfying(
              TierException.class,
              missing -> assertThat(missing.errorCode()).isEqualTo(TierErrorCode.BOARD_NOT_FOUND));
    }

    @Test
    @DisplayName("#5 S 줄에 포스터 있는 작품이 없으면 og:image·og:image:alt가 틀 값 그대로다")
    void keepsDefaultImageForEmptyS() {
      board("빈 티어표");

      Document document = Jsoup.parse(service.page(BOARD_ID, null));

      assertThat(meta(document, "property", "og:image")).isEqualTo(WEB + "/og-image.jpg");
      assertThat(meta(document, "property", "og:image:alt")).isEqualTo("기본 그림 설명");
    }

    @Test
    @DisplayName("#8 제목의 HTML은 글자로만 들어가고 태그가 생기지 않는다")
    void escapesTitle() {
      board("<script>x</script>", "posters/red.webp");

      Document document = Jsoup.parse(service.page(BOARD_ID, null));

      assertThat(meta(document, "property", "og:title"))
          .isEqualTo("<script>x</script> — 온라인 애니 티어표");
      assertThat(document.select("script"))
          .noneSatisfy(script -> assertThat(script.data()).isEqualTo("x"));
    }
  }

  @Nested
  @DisplayName("그림")
  class Image {

    @Test
    @DisplayName("#9 지금 판이면 WebP·JPEG 포스터를 섞어 1200×630 PNG를 그린다")
    void drawsCurrentVersion() throws IOException {
      board("가을 신작", "posters/red.webp", "posters/blue.jpg");
      String version =
          TierWebPageService.version("가을 신작", List.of("posters/red.webp", "posters/blue.jpg"));

      TierOgImageResult result = service.image(BOARD_ID, version);

      BufferedImage image = ImageIO.read(new ByteArrayInputStream(result.png()));
      assertThat(result.location()).isNull();
      assertThat(image.getWidth()).isEqualTo(1200);
      assertThat(image.getHeight()).isEqualTo(630);
    }

    @Test
    @DisplayName("#10 다른 판이면 그리지 않고 지금 판 주소로 보낸다")
    void redirectsOldVersion() {
      board("가을 신작", "posters/red.webp");

      TierOgImageResult result = service.image(BOARD_ID, "000000000000");

      assertThat(result.png()).isNull();
      assertThat(result.location()).isEqualTo(currentImage("가을 신작", "posters/red.webp"));
    }

    @Test
    @DisplayName("#11 없는 티어표·형식이 틀린 boardId·빈 S 줄은 기본 그림으로 보낸다")
    void redirectsToDefault() {
      when(boards.findByUid(BOARD_ID)).thenReturn(Optional.empty());
      assertThat(service.image(BOARD_ID, "000000000000").location())
          .isEqualTo(WEB + "/og-image.jpg");

      assertThat(service.image("not-a-board", "000000000000").location())
          .isEqualTo(WEB + "/og-image.jpg");
      verify(boards, never()).findByUid("not-a-board");

      board("빈 티어표");
      assertThat(service.image(BOARD_ID, TierWebPageService.version("빈 티어표", List.of())).location())
          .isEqualTo(WEB + "/og-image.jpg");
    }

    @Test
    @DisplayName("#12 포스터 하나가 응답하지 않거나 없으면 나머지로 그리고, 전부 실패하면 기본 그림으로 보낸다")
    void skipsFailedPosters() {
      board("가을 신작", "posters/slow.jpg", "posters/missing.jpg", "posters/red.webp");
      String version =
          TierWebPageService.version(
              "가을 신작", List.of("posters/slow.jpg", "posters/missing.jpg", "posters/red.webp"));
      assertThat(service.image(BOARD_ID, version).png()).isNotNull();

      board("다 깨짐", "posters/missing.jpg");
      assertThat(
              service
                  .image(
                      BOARD_ID, TierWebPageService.version("다 깨짐", List.of("posters/missing.jpg")))
                  .location())
          .isEqualTo(WEB + "/og-image.jpg");
    }
  }

  @Test
  @DisplayName("#13 판은 제목·S 줄 순서·포스터 키가 바뀌면 바뀌고, 같은 내용이면 같다")
  void versionFollowsContent() {
    String base = TierWebPageService.version("가을", List.of("a.jpg", "b.jpg"));

    assertThat(base).matches("[0-9a-f]{12}");
    assertThat(TierWebPageService.version("가을", List.of("a.jpg", "b.jpg"))).isEqualTo(base);
    assertThat(TierWebPageService.version("겨울", List.of("a.jpg", "b.jpg"))).isNotEqualTo(base);
    assertThat(TierWebPageService.version("가을", List.of("b.jpg", "a.jpg"))).isNotEqualTo(base);
    assertThat(TierWebPageService.version("가을", List.of("a.jpg", "c.jpg"))).isNotEqualTo(base);
  }
}
