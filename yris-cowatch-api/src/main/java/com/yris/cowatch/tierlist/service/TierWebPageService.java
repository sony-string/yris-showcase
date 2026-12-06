package com.yris.cowatch.tierlist.service;

import com.yris.cowatch.common.asset.AssetUrlFactory;
import com.yris.cowatch.tierlist.dto.interdomain.result.TierOgImageResult;
import com.yris.cowatch.tierlist.repository.TierBoardRepository;
import com.yris.cowatch.tierlist.repository.TierBoardRepository.BoardRow;
import com.yris.cowatch.tierlist.repository.TierBoardRepository.PreviewRow;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import javax.imageio.ImageIO;
import lombok.extern.slf4j.Slf4j;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.springframework.stereotype.Service;

/**
 * 티어표 공유 미리보기 — 첫 HTML과 미리보기 그림(R-13, LD-13·LD-14). 미리보기 로봇은 스크립트를 돌리지 않아 첫 HTML에 메타가 있어야 한다.
 *
 * <p>RDS만 읽는다 — 이동은 5초 반영(LD-3) 뒤에 그림·판에 보인다. S 줄은 목록 카드 미리보기와 같은 고르기다(정렬 키·작품 순, 보이는 작품 중 포스터 있는
 * 것).
 *
 * <p><b>판</b>: 제목과 그리는 S 줄 포스터 키(순서대로)의 SHA-256 앞 12자다. 그림 주소에 넣어 내용이 바뀌면 주소가 바뀌고, CloudFront가 판
 * 주소마다 한 번만 그리게 한다. 옛 판·없는 판은 그리지 않고 지금 판 주소로 보낸다.
 */
@Slf4j
@Service
public class TierWebPageService {

  private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(1);
  private static final Duration POSTER_TIMEOUT = Duration.ofSeconds(2);
  private static final String HEAD_MARKER = "data-yris-head";

  private final TierBoardRepository boards;
  private final TierWebPageTemplate template;
  private final TierOgImageRenderer renderer;
  private final AssetUrlFactory assets;
  private final String webOrigin;
  private final HttpClient posterClient;

  public TierWebPageService(
      TierBoardRepository boards,
      TierWebPageTemplate template,
      TierOgImageRenderer renderer,
      AssetUrlFactory assets,
      TierWebPageProperties properties) {
    this.boards = boards;
    this.template = template;
    this.renderer = renderer;
    this.assets = assets;
    this.webOrigin = properties.origin();
    this.posterClient = HttpClient.newBuilder().connectTimeout(CONNECT_TIMEOUT).build();
  }

  /**
   * 배포된 웹 {@code index.html}의 머리를 이 티어표에 맞게 바꾼 첫 HTML.
   *
   * @param shareLang 공유 링크의 {@code share_lang} — {@code en}이면 영어, 그 밖(없음 포함)은 한국어
   * @throws TierException 없는 티어표(404) · 앱 HTML 틀을 한 번도 읽지 못함(503)
   */
  public String page(String boardId, String shareLang) {
    BoardRow board =
        board(boardId).orElseThrow(() -> new TierException(TierErrorCode.BOARD_NOT_FOUND));
    List<String> posterKeys = posterKeys(board);
    PageText text = "en".equals(shareLang) ? PageText.EN : PageText.KO;
    String title = text.title().formatted(board.title());

    Document document = Jsoup.parse(template.html());
    document.outputSettings().prettyPrint(false);
    Element head = document.head();
    document.getElementsByTag("html").attr("lang", text.lang());
    document.title(title);
    meta(head, "name", "description", text.description());
    meta(head, "property", "og:title", title);
    meta(head, "property", "og:description", text.description());
    meta(head, "property", "og:url", webOrigin + "/event/tierlists/" + board.boardUid());
    if (!posterKeys.isEmpty()) {
      // S 줄에 그릴 포스터가 없으면 틀의 기본 그림·설명을 그대로 둔다.
      meta(
          head,
          "property",
          "og:image",
          imageUrl(board.boardUid(), version(board.title(), posterKeys)));
      meta(head, "property", "og:image:alt", text.imageAlt().formatted(board.title()));
    }
    meta(head, "property", "og:locale", text.locale());
    // 웹 화면도 검색 제외다. 웹이 쓰는 표시를 붙여 앱이 뜨며 자기 것으로 바꾸게 한다 — 붙이지 않으면 두 벌이 된다.
    head.getElementsByAttributeValue("name", "robots").remove();
    head.appendElement("meta")
        .attr("name", "robots")
        .attr("content", "noindex")
        .attr(HEAD_MARKER, "");
    return document.outerHtml();
  }

  /**
   * 미리보기 그림 — 요청한 판이 지금 판이면 그리고, 아니면 옮겨 갈 주소를 준다. 404를 주지 않는다 — 웹 CloudFront가 404를 앱 HTML로 바꿔 그림
   * 자리에 HTML이 나간다.
   */
  public TierOgImageResult image(String boardId, String version) {
    Optional<BoardRow> found = board(boardId);
    if (found.isEmpty()) {
      return TierOgImageResult.redirect(defaultImageUrl());
    }
    BoardRow board = found.get();
    List<String> posterKeys = posterKeys(board);
    if (posterKeys.isEmpty()) {
      return TierOgImageResult.redirect(defaultImageUrl());
    }
    String current = version(board.title(), posterKeys);
    if (!current.equals(version)) {
      return TierOgImageResult.redirect(imageUrl(board.boardUid(), current));
    }
    List<BufferedImage> posters = posters(posterKeys);
    if (posters.isEmpty()) {
      return TierOgImageResult.redirect(defaultImageUrl());
    }
    try {
      return TierOgImageResult.drawn(renderer.render(board.title(), posters));
    } catch (IOException | RuntimeException drawFailed) {
      log.warn("미리보기 그림을 그리지 못해 기본 그림으로 보냅니다: boardId={}", boardId, drawFailed);
      return TierOgImageResult.redirect(defaultImageUrl());
    }
  }

  /** 제목과 S 줄 포스터 키(순서대로)의 SHA-256 앞 12자(16진수 소문자). */
  static String version(String title, List<String> posterKeys) {
    try {
      byte[] digest =
          MessageDigest.getInstance("SHA-256")
              .digest(
                  (title + "\n" + String.join("\n", posterKeys)).getBytes(StandardCharsets.UTF_8));
      return HexFormat.of().formatHex(digest).substring(0, 12);
    } catch (NoSuchAlgorithmException unsupported) {
      throw new IllegalStateException("SHA-256이 없습니다", unsupported);
    }
  }

  private Optional<BoardRow> board(String boardId) {
    return TierInputs.isBoardId(boardId) ? boards.findByUid(boardId) : Optional.empty();
  }

  private List<String> posterKeys(BoardRow board) {
    return boards.previews(List.of(board.id()), TierOgImageRenderer.MAX_POSTERS).stream()
        .filter(row -> "S".equals(row.tier()))
        .map(PreviewRow::posterAssetKey)
        .toList();
  }

  private String imageUrl(String boardId, String version) {
    return webOrigin + "/event/tierlists/" + boardId + "/og/" + version + ".png";
  }

  private String defaultImageUrl() {
    return webOrigin + "/og-image.jpg";
  }

  /** 포스터를 동시에 받는다. 제한 시간 안에 못 받거나 읽지 못한 포스터는 빼고 순서는 지킨다. */
  private List<BufferedImage> posters(List<String> posterKeys) {
    Instant deadline = Instant.now().plus(POSTER_TIMEOUT);
    List<CompletableFuture<HttpResponse<byte[]>>> requests =
        posterKeys.stream().map(this::request).toList();
    List<BufferedImage> posters = new ArrayList<>();
    for (int i = 0; i < requests.size(); i++) {
      BufferedImage poster = poster(requests.get(i), deadline, posterKeys.get(i));
      if (poster != null) {
        posters.add(poster);
      }
    }
    return posters;
  }

  private CompletableFuture<HttpResponse<byte[]>> request(String posterKey) {
    try {
      HttpRequest request =
          HttpRequest.newBuilder(URI.create(assets.absoluteUrl(posterKey)))
              .timeout(POSTER_TIMEOUT)
              .GET()
              .build();
      return posterClient.sendAsync(request, HttpResponse.BodyHandlers.ofByteArray());
    } catch (RuntimeException badUrl) {
      return CompletableFuture.failedFuture(badUrl);
    }
  }

  private BufferedImage poster(
      CompletableFuture<HttpResponse<byte[]>> request, Instant deadline, String posterKey) {
    try {
      long waitMillis = Math.max(0, Duration.between(Instant.now(), deadline).toMillis());
      HttpResponse<byte[]> response = request.get(waitMillis, TimeUnit.MILLISECONDS);
      if (response.statusCode() != 200) {
        log.warn("포스터를 받지 못해 뺍니다: key={}, status={}", posterKey, response.statusCode());
        return null;
      }
      BufferedImage poster = ImageIO.read(new ByteArrayInputStream(response.body()));
      if (poster == null) {
        log.warn("포스터 형식을 읽지 못해 뺍니다: key={}", posterKey);
      }
      return poster;
    } catch (InterruptedException interrupted) {
      Thread.currentThread().interrupt();
      request.cancel(true);
      return null;
    } catch (ExecutionException | TimeoutException | IOException failed) {
      request.cancel(true);
      log.warn("포스터를 받지 못해 뺍니다: key={}", posterKey, failed);
      return null;
    }
  }

  /** 머리의 그 메타를 찾아 값을 바꾸고, 없으면 끝에 단다. */
  private static void meta(Element head, String key, String name, String content) {
    head.getElementsByTag("meta").stream()
        .filter(meta -> name.equals(meta.attr(key)))
        .findFirst()
        .orElseGet(() -> head.appendElement("meta").attr(key, name))
        .attr("content", content);
  }

  /**
   * 미리보기 문구 — 웹 번역 문구의 사본이다. 웹 키: 제목 {@code meta.tierBoard.title}, 설명 {@code
   * meta.tierList.description}.
   *
   * @param title 제목 꼴({@code %s} = 티어표 제목)
   * @param imageAlt 그림 설명 꼴({@code %s} = 티어표 제목)
   */
  private record PageText(
      String lang, String locale, String title, String description, String imageAlt) {

    static final PageText KO =
        new PageText(
            "ko",
            "ko_KR",
            "%s — 온라인 애니 티어표",
            "남이 만든 애니 티어표를 구경하고, 마음에 안 들면 직접 옮겨 보세요. 누구나 함께 옮기는 실시간 티어표예요.",
            "%s 티어표의 S줄");
    static final PageText EN =
        new PageText(
            "en",
            "en_US",
            "%s — Not My Anime Tier List",
            "Browse anime tier lists other people made, and if you disagree, move things yourself."
                + " Everyone edits together in real time.",
            "S tier of %s");
  }
}
