package com.yris.cowatch.tierlist.service;

import java.awt.Color;
import java.awt.Font;
import java.awt.FontFormatException;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.font.FontRenderContext;
import java.awt.geom.Ellipse2D;
import java.awt.geom.RoundRectangle2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import javax.imageio.ImageIO;
import org.springframework.stereotype.Component;

/**
 * 공유 미리보기 그림 — 1200×630 PNG(LD-14). 위에 제목(띄어쓰기에서 줄을 바꿔 2줄까지, 넘치면 말줄임), 가운데에 S 줄(줄 머리 「S」와 포스터
 * 5장까지), 오른쪽 아래에 {@code yris.live}를 그린다. 언어별 문장은 넣지 않아 어느 언어로 공유해도 같은 그림이다.
 *
 * <p>글꼴은 함께 싣는 Noto Sans KR Bold({@code fonts/}, OFL)다 — 컨테이너에 한글 글꼴이 없다. 한글·가나·한자를 그리고, 글꼴에 없는
 * 글자(이모지 등)는 빈 네모로 나온다. 색은 웹 기본 미리보기 그림({@code og-image.jpg})의 보라 바탕과 웹 S 줄 머리 색({@code
 * --color-tier-s})이다.
 */
@Component
class TierOgImageRenderer {

  static final int WIDTH = 1200;
  static final int HEIGHT = 630;
  static final int MAX_POSTERS = 5;

  private static final int MARGIN = 64;
  private static final int TITLE_TOP = 56;
  private static final int TITLE_LINE_HEIGHT = 72;
  private static final int TITLE_MAX_LINES = 2;
  private static final int LANE_TOP = 220;
  private static final int LANE_PADDING = 12;
  private static final int BADGE_WIDTH = 96;
  private static final int POSTER_WIDTH = 180;
  private static final int POSTER_HEIGHT = 270;
  private static final int POSTER_GAP = 12;
  private static final String SITE = "yris.live";

  /** 그릴 때와 같은 글자 재기 — 앤티에일리어싱·분수 너비를 켠다. */
  private static final FontRenderContext TEXT_CONTEXT = new FontRenderContext(null, true, true);

  private static final Color BACKGROUND = new Color(0x1c1638);
  private static final Color CIRCLE = new Color(0x2a2158);
  private static final Color LANE = new Color(0x2a2257);
  private static final Color TITLE = new Color(0xf4f1ff);
  private static final Color SITE_TEXT = new Color(0x9d8fd6);
  private static final Color TIER_S = new Color(0xf4a3a3);

  private final Font titleFont;
  private final Font badgeFont;
  private final Font siteFont;

  TierOgImageRenderer() {
    Font base;
    try (InputStream font =
        TierOgImageRenderer.class.getResourceAsStream("/fonts/NotoSansKR-Bold.ttf")) {
      if (font == null) {
        throw new IllegalStateException("미리보기 글꼴 fonts/NotoSansKR-Bold.ttf가 없습니다");
      }
      base = Font.createFont(Font.TRUETYPE_FONT, font);
    } catch (IOException | FontFormatException unreadable) {
      throw new IllegalStateException("미리보기 글꼴을 읽지 못했습니다", unreadable);
    }
    titleFont = base.deriveFont(56f);
    badgeFont = base.deriveFont(64f);
    siteFont = base.deriveFont(26f);
    // WebP 읽기 플러그인을 ImageIO에 올린다 — 처음 ImageIO를 부른 스레드의 클래스 로더가 플러그인을 못 보면 빠진다.
    ImageIO.scanForPlugins();
  }

  /**
   * @param title 티어표 제목
   * @param posters S 줄 포스터(앞에서부터 {@value #MAX_POSTERS}장까지 그린다)
   * @return PNG 바이트
   */
  byte[] render(String title, List<BufferedImage> posters) throws IOException {
    BufferedImage image = new BufferedImage(WIDTH, HEIGHT, BufferedImage.TYPE_INT_RGB);
    Graphics2D g = image.createGraphics();
    try {
      g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
      g.setRenderingHint(
          RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
      g.setRenderingHint(
          RenderingHints.KEY_FRACTIONALMETRICS, RenderingHints.VALUE_FRACTIONALMETRICS_ON);
      g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
      g.setRenderingHint(
          RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
      drawBackground(g);
      drawTitle(g, title);
      drawLane(g, posters);
      drawSite(g);
    } finally {
      g.dispose();
    }
    ByteArrayOutputStream png = new ByteArrayOutputStream();
    ImageIO.write(image, "png", png);
    return png.toByteArray();
  }

  private static void drawBackground(Graphics2D g) {
    g.setColor(BACKGROUND);
    g.fillRect(0, 0, WIDTH, HEIGHT);
    g.setColor(CIRCLE);
    g.fill(new Ellipse2D.Double(WIDTH - 260, -220, 440, 440));
    g.fill(new Ellipse2D.Double(-200, HEIGHT - 120, 360, 360));
  }

  /** 제목 자리(2줄 높이)의 세로 가운데에 줄들을 놓는다. */
  private void drawTitle(Graphics2D g, String title) {
    List<String> lines = titleLines(title);
    g.setFont(titleFont);
    g.setColor(TITLE);
    FontMetrics metrics = g.getFontMetrics();
    int y =
        TITLE_TOP
            + (TITLE_MAX_LINES - lines.size()) * TITLE_LINE_HEIGHT / 2
            + (TITLE_LINE_HEIGHT - metrics.getHeight()) / 2
            + metrics.getAscent();
    for (String line : lines) {
      g.drawString(line, MARGIN, y);
      y += TITLE_LINE_HEIGHT;
    }
  }

  /** 웹 티어표의 한 줄처럼 — 줄 바탕 위에 줄 머리 「S」와 포스터를 왼쪽부터 놓는다. */
  private void drawLane(Graphics2D g, List<BufferedImage> posters) {
    int laneHeight = POSTER_HEIGHT + 2 * LANE_PADDING;
    g.setColor(LANE);
    g.fill(new RoundRectangle2D.Double(MARGIN, LANE_TOP, WIDTH - 2 * MARGIN, laneHeight, 20, 20));
    g.setColor(TIER_S);
    g.fill(new RoundRectangle2D.Double(MARGIN, LANE_TOP, BADGE_WIDTH, laneHeight, 20, 20));
    g.setFont(badgeFont);
    g.setColor(BACKGROUND);
    FontMetrics metrics = g.getFontMetrics();
    g.drawString(
        "S",
        MARGIN + (BADGE_WIDTH - metrics.stringWidth("S")) / 2,
        LANE_TOP + (laneHeight - metrics.getHeight()) / 2 + metrics.getAscent());

    int x = MARGIN + BADGE_WIDTH + 16;
    int y = LANE_TOP + LANE_PADDING;
    for (BufferedImage poster : posters.subList(0, Math.min(MAX_POSTERS, posters.size()))) {
      Graphics2D clipped = (Graphics2D) g.create();
      try {
        clipped.clip(new RoundRectangle2D.Double(x, y, POSTER_WIDTH, POSTER_HEIGHT, 10, 10));
        drawCover(clipped, poster, x, y);
      } finally {
        clipped.dispose();
      }
      x += POSTER_WIDTH + POSTER_GAP;
    }
  }

  /** 2:3 칸을 채우도록 포스터의 가운데를 잘라 그린다. */
  private static void drawCover(Graphics2D g, BufferedImage poster, int x, int y) {
    double scale =
        Math.max(
            (double) POSTER_WIDTH / poster.getWidth(), (double) POSTER_HEIGHT / poster.getHeight());
    int sourceWidth = (int) Math.round(POSTER_WIDTH / scale);
    int sourceHeight = (int) Math.round(POSTER_HEIGHT / scale);
    int sourceX = (poster.getWidth() - sourceWidth) / 2;
    int sourceY = (poster.getHeight() - sourceHeight) / 2;
    g.drawImage(
        poster,
        x,
        y,
        x + POSTER_WIDTH,
        y + POSTER_HEIGHT,
        sourceX,
        sourceY,
        sourceX + sourceWidth,
        sourceY + sourceHeight,
        null);
  }

  private void drawSite(Graphics2D g) {
    g.setFont(siteFont);
    g.setColor(SITE_TEXT);
    g.drawString(SITE, WIDTH - MARGIN - g.getFontMetrics().stringWidth(SITE), HEIGHT - 44);
  }

  /**
   * 제목을 {@value #TITLE_MAX_LINES}줄로 나눈다 — 띄어쓰기에서 줄을 바꾸고(한 단어가 한 줄보다 길면 글자 사이에서), 마지막 줄에 남은 것은
   * 말줄임한다.
   */
  List<String> titleLines(String title) {
    Font font = titleFont;
    int maxWidth = WIDTH - 2 * MARGIN;
    FontRenderContext context = TEXT_CONTEXT;
    List<String> lines = new ArrayList<>();
    String rest = title.strip();
    while (!rest.isEmpty() && lines.size() < TITLE_MAX_LINES - 1) {
      int end = fittingLength(rest, font, maxWidth, context);
      if (end == rest.length()) {
        break;
      }
      int space = rest.lastIndexOf(' ', end);
      int cut = space > 0 ? space : end;
      lines.add(rest.substring(0, cut).strip());
      rest = rest.substring(cut).strip();
    }
    if (!rest.isEmpty()) {
      lines.add(ellipsize(rest, font, maxWidth, context));
    }
    return lines;
  }

  /** 한 줄에 들어가는 앞부분의 길이(코드 포인트 경계, 적어도 한 글자). */
  private static int fittingLength(
      String text, Font font, int maxWidth, FontRenderContext context) {
    int end = 0;
    while (end < text.length()) {
      int next = text.offsetByCodePoints(end, 1);
      if (font.getStringBounds(text, 0, next, context).getWidth() > maxWidth) {
        break;
      }
      end = next;
    }
    return Math.max(end, text.offsetByCodePoints(0, 1));
  }

  private static String ellipsize(String text, Font font, int maxWidth, FontRenderContext context) {
    if (font.getStringBounds(text, context).getWidth() <= maxWidth) {
      return text;
    }
    String cut = text;
    while (!cut.isEmpty() && font.getStringBounds(cut + "…", context).getWidth() > maxWidth) {
      cut = cut.substring(0, cut.offsetByCodePoints(cut.length(), -1));
    }
    return cut.strip() + "…";
  }
}
