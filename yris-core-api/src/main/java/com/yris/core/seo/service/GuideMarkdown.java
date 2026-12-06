package com.yris.core.seo.service;

import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.jsoup.nodes.Element;

/**
 * 블록 본문 글의 마크다운을 HTML 요소로 옮긴다 — 웹 {@code src/blocks/Markdown.tsx}와 같은 부분 문법이다.
 *
 * <p>받는 문법은 문단(빈 줄) · 줄바꿈 · 목록({@code - } · {@code 1. }) · 제목 줄({@code # }) · 굵게({@code **}) ·
 * 기울임({@code *})이다. 링크·취소선은 일부러 풀지 않는다 — 스포일러 가림 표기가 {@code [???](으)로} · {@code ~~의 거인} 꼴로 본문에 실려
 * 와서, 풀면 가림 문구가 깨진다. 글은 글 노드로만 넣으므로 본문에 섞인 HTML은 글자로 남는다.
 */
final class GuideMarkdown {

  private static final Pattern BLANK_LINES = Pattern.compile("\\n{2,}");
  private static final Pattern BULLET = Pattern.compile("^- +(.*)$");
  private static final Pattern NUMBERED = Pattern.compile("^\\d+\\. +(.*)$");
  private static final Pattern HEADING = Pattern.compile("^#{1,6} +(.*)$");
  private static final Pattern EMPHASIS = Pattern.compile("\\*\\*(.+?)\\*\\*|\\*(.+?)\\*");

  private GuideMarkdown() {}

  /** {@code text}를 문단·목록으로 나눠 {@code parent} 끝에 붙인다. 빈 글이면 아무것도 붙이지 않는다. */
  static void append(Element parent, String text) {
    if (text == null || text.isBlank()) {
      return;
    }
    for (String block : BLANK_LINES.split(text.replace("\r\n", "\n").replace('\r', '\n'))) {
      if (!block.isBlank()) {
        appendBlock(parent, block.strip());
      }
    }
  }

  /** 한 줄 글 안의 굵게·기울임만 풀어 {@code parent} 끝에 붙인다. */
  static void appendInline(Element parent, String text) {
    Matcher matcher = EMPHASIS.matcher(text);
    int last = 0;
    while (matcher.find()) {
      parent.appendText(text.substring(last, matcher.start()));
      if (matcher.group(1) != null) {
        parent.appendElement("strong").appendText(matcher.group(1));
      } else {
        parent.appendElement("em").appendText(matcher.group(2));
      }
      last = matcher.end();
    }
    parent.appendText(text.substring(last));
  }

  private static void appendBlock(Element parent, String block) {
    Element paragraph = null;
    Element list = null;
    for (String rawLine : block.split("\n")) {
      String line = rawLine.strip();
      if (line.isEmpty()) {
        continue;
      }
      Matcher bullet = BULLET.matcher(line);
      Matcher numbered = NUMBERED.matcher(line);
      Matcher heading = HEADING.matcher(line);
      if (bullet.matches() || numbered.matches()) {
        String tag = bullet.matches() ? "ul" : "ol";
        if (list == null || !list.tagName().equals(tag)) {
          list = parent.appendElement(tag);
        }
        appendInline(
            list.appendElement("li"), bullet.matches() ? bullet.group(1) : numbered.group(1));
        paragraph = null;
      } else if (heading.matches()) {
        appendInline(parent.appendElement("p").appendElement("strong"), heading.group(1));
        paragraph = null;
        list = null;
      } else {
        if (paragraph == null) {
          paragraph = parent.appendElement("p");
        } else {
          paragraph.appendElement("br");
        }
        appendInline(paragraph, line);
        list = null;
      }
    }
  }
}
