package com.yris.core.seo.service;

import com.yris.core.guide.dto.interdomain.result.EpisodeDisplayNumbersResult;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import org.jsoup.nodes.Element;
import tools.jackson.databind.JsonNode;

/**
 * 가이드 블록 하나를 글로 옮긴다 — 첫 HTML을 읽는 검색·AI 수집기용이다.
 *
 * <p>view 모양의 정본은 {@code yris-guide-generator/contracts/fe-view/}, 웹 스키마는 yris-core-web {@code
 * src/schemas/blocks/index.ts}다. 글만 옮기고 이미지·색·좌표 같은 그림 정보는 버린다. 웹이 마크다운으로 그리는 칸은 {@link
 * GuideMarkdown}으로 옮긴다.
 *
 * <p><b>모양이 어긋나도 페이지를 깨지 않는다.</b> 칸이 빠졌거나 종류가 다르면 그 칸만 건너뛴다. 모르는 블록 종류는 view 안의 글을 문단으로 옮긴다 — 계약이
 * 먼저 넓어져도 본문이 빠지지 않는다.
 */
final class GuideBlockHtml {

  /** 모르는 블록에서 글로 옮기지 않는 값 — 주소·색 코드·식별자 같은 기계 값이다. */
  private static final Pattern MACHINE_VALUE =
      Pattern.compile("^(https?://\\S+|#[0-9a-fA-F]{3,8}|[a-z0-9_\\-:./]+)$");

  private final GuidePageText text;
  private final EpisodeDisplayNumbersResult displayNumbers;

  /**
   * @param displayNumbers 항목 회차(단서·타임라인)를 표시 번호로 적는 표 — 블록 payload는 시즌 안 번호를 싣는다
   */
  GuideBlockHtml(GuidePageText text, EpisodeDisplayNumbersResult displayNumbers) {
    this.text = text;
    this.displayNumbers = displayNumbers;
  }

  /** {@code section} 끝에 블록 본문을 붙인다. */
  void append(Element section, String type, JsonNode view) {
    switch (type) {
      case "episode-summary" -> episodeSummary(section, view);
      case "character-graph" -> characterGraph(section, view);
      case "season-summary" -> seasonSummary(section, view);
      case "clue-board" -> stampedItems(section, view.path("clue"));
      case "timeline" -> stampedItems(section, view.path("timeline"));
      case "music-releases" -> musicReleases(section, view);
      case "world-memo" -> titledItems(section, view.path("worldMemo"));
      case "battle-record" -> battleRecord(section, view);
      case "deduction-board" -> deductionBoard(section, view);
      case "ability-table" -> abilityTable(section, view);
      default -> unknown(section, view);
    }
  }

  private void episodeSummary(Element section, JsonNode view) {
    String episodeTitle = string(view, "epTitle");
    if (!episodeTitle.isEmpty()) {
      section.appendElement("p").appendElement("strong").appendText(episodeTitle);
    }
    GuideMarkdown.append(section, string(view, "synopsisText"));
    titledItems(section, view.path("summaryBase"));
  }

  private void characterGraph(Element section, JsonNode view) {
    for (JsonNode character : array(view.path("characters"))) {
      String name = string(character, "name");
      if (name.isEmpty()) {
        continue;
      }
      String alias = string(character, "alias");
      section
          .appendElement("h3")
          .appendText(alias.isEmpty() || alias.equals(name) ? name : name + " (" + alias + ")");
      List<String> groups = strings(character.path("groupTag"));
      if (!groups.isEmpty()) {
        section.appendElement("p").appendText(String.join(" · ", groups));
      }
      GuideMarkdown.append(section, string(character, "description"));
      Element details = null;
      for (JsonNode detail : array(character.path("subDescription"))) {
        if (details == null) {
          details = section.appendElement("ul");
        }
        Element item = details.appendElement("li");
        appendTitle(item, string(detail, "title"));
        GuideMarkdown.append(item, string(detail, "content"));
      }
      Element relations = null;
      for (JsonNode relation : array(character.path("relations"))) {
        String other = string(relation, "characterName");
        if (other.isEmpty()) {
          continue;
        }
        if (relations == null) {
          relations = section.appendElement("ul");
        }
        Element item = relations.appendElement("li");
        item.appendElement("strong").appendText(other);
        List<String> tags = strings(relation.path("tag"));
        if (!tags.isEmpty()) {
          item.appendText(" (" + String.join(", ", tags) + ")");
        }
        GuideMarkdown.append(item, string(relation, "description"));
      }
    }
  }

  private void seasonSummary(Element section, JsonNode view) {
    for (JsonNode season : array(view.path("season"))) {
      String title = string(season, "summaryTitle");
      Element heading = section.appendElement("h3");
      heading.appendText(text.seasonName(season.path("seasonNum").asInt()));
      if (!title.isEmpty()) {
        heading.appendText(" — " + title);
      }
      int start = season.path("startEpNum").asInt();
      int end = season.path("endEpNum").asInt();
      if (start > 0 && end > 0) {
        section.appendElement("p").appendText(text.episodeRange(start, end));
      }
      GuideMarkdown.append(section, string(season, "summaryDescription"));
    }
  }

  /** 회차가 찍힌 항목(단서·타임라인). */
  private void stampedItems(Element section, JsonNode items) {
    Element list = null;
    for (JsonNode node : array(items)) {
      if (list == null) {
        list = section.appendElement("ul");
      }
      Element item = list.appendElement("li");
      appendTitle(item, string(node, "title"));
      int season = node.path("seasonNumber").asInt();
      int episode = node.path("episodeNumber").asInt();
      if (season > 0 && episode > 0) {
        item.appendText(
            " (" + text.episodeLabel(season, displayNumbers.displayOf(season, episode)) + ")");
      }
      GuideMarkdown.append(item, string(node, "description"));
    }
  }

  /** 제목·설명 항목(요약 항목·세계관 메모). */
  private void titledItems(Element section, JsonNode items) {
    Element list = null;
    for (JsonNode node : array(items)) {
      if (list == null) {
        list = section.appendElement("ul");
      }
      Element item = list.appendElement("li");
      appendTitle(item, string(node, "title"));
      GuideMarkdown.append(item, string(node, "description"));
    }
  }

  /** 곡 제목·종류만 — 링크는 브랜드 표기 요건이 있는 버튼이라 웹 화면에만 둔다. */
  private void musicReleases(Element section, JsonNode view) {
    Element list = null;
    for (JsonNode music : array(view.path("music"))) {
      String title = string(music, "title");
      if (title.isEmpty()) {
        continue;
      }
      if (list == null) {
        list = section.appendElement("ul");
      }
      String kind = string(music, "type");
      list.appendElement("li").appendText(kind.isEmpty() ? title : title + " (" + kind + ")");
    }
  }

  private void battleRecord(Element section, JsonNode view) {
    GuideMarkdown.append(section, string(view, "note"));
    for (JsonNode battle : array(view.path("battle"))) {
      section.appendElement("h3").appendText(string(battle, "title"));
      String subtitle = string(battle, "titleSub");
      int start = battle.path("startEp").asInt();
      String range = "";
      if (start > 0) {
        JsonNode end = battle.path("endEp");
        range =
            end.isNumber() && end.asInt() > 0
                ? text.episodeRange(start, end.asInt())
                : text.openEpisodeRange(start);
      }
      String meta =
          String.join(" · ", List.of(subtitle, range).stream().filter(s -> !s.isEmpty()).toList());
      if (!meta.isEmpty()) {
        section.appendElement("p").appendText(meta);
      }
      labeled(section, "battle.place", string(battle, "place"));
      labeled(section, "battle.cause", string(battle, "cause"));
      Element sides = null;
      for (JsonNode side : array(battle.path("sides"))) {
        if (sides == null) {
          String sidesLabel = string(battle, "sidesLabel");
          section
              .appendElement("p")
              .appendElement("strong")
              .appendText(sidesLabel.isEmpty() ? text.label("battle.sides") : sidesLabel);
          sides = section.appendElement("ul");
        }
        Element item = sides.appendElement("li");
        item.appendElement("strong").appendText(string(side, "name"));
        List<String> forces = new ArrayList<>();
        for (JsonNode force : array(side.path("forces"))) {
          String members = String.join(", ", strings(force.path("members")));
          String role = string(force, "role");
          forces.add(role.isEmpty() ? members : role + ": " + members);
        }
        if (!forces.isEmpty()) {
          item.appendText(" — " + String.join(" / ", forces));
        }
      }
      labeled(section, "battle.result", string(battle, "result"));
      List<String> aftermath = strings(battle.path("aftermath"));
      if (!aftermath.isEmpty()) {
        section
            .appendElement("p")
            .appendElement("strong")
            .appendText(text.label("battle.aftermath"));
        Element list = section.appendElement("ul");
        aftermath.forEach(line -> GuideMarkdown.appendInline(list.appendElement("li"), line));
      }
    }
  }

  private void deductionBoard(Element section, JsonNode view) {
    JsonNode columns = view.path("columns");
    for (String column : List.of("fact", "evidence", "inference", "suspicion")) {
      List<JsonNode> items = array(columns.path(column));
      if (items.isEmpty()) {
        continue;
      }
      section.appendElement("h3").appendText(text.label("deduction." + column));
      Element list = section.appendElement("ul");
      for (JsonNode node : items) {
        Element item = list.appendElement("li");
        appendTitle(item, string(node, "title"));
        GuideMarkdown.append(item, string(node, "detail"));
      }
    }
  }

  private void abilityTable(Element section, JsonNode view) {
    String caption = string(view, "caption");
    if (!caption.isEmpty()) {
      section.appendElement("p").appendText(caption);
    }
    List<JsonNode> rows = array(view.path("rows"));
    if (rows.isEmpty()) {
      return;
    }
    Element table = section.appendElement("table");
    Element head = table.appendElement("thead").appendElement("tr");
    for (String column : List.of("user", "ability", "description")) {
      head.appendElement("th").appendText(text.label("ability." + column));
    }
    Element body = table.appendElement("tbody");
    for (JsonNode row : rows) {
      Element tr = body.appendElement("tr");
      tr.appendElement("td").appendText(string(row, "user"));
      tr.appendElement("td").appendText(string(row, "ability"));
      GuideMarkdown.append(tr.appendElement("td"), string(row, "description"));
    }
  }

  /** 모르는 블록 — view 안의 사람이 읽는 글을 문단으로. */
  private void unknown(Element section, JsonNode view) {
    List<String> lines = new ArrayList<>();
    collectText(view, lines);
    lines.forEach(line -> GuideMarkdown.append(section, line));
  }

  private static void collectText(JsonNode node, List<String> lines) {
    if (node.isString()) {
      String value = node.stringValue().strip();
      if (!value.isEmpty() && !MACHINE_VALUE.matcher(value).matches()) {
        lines.add(value);
      }
      return;
    }
    if (node.isContainer()) {
      for (JsonNode child : node) {
        collectText(child, lines);
      }
    }
  }

  private void labeled(Element section, String labelKey, String body) {
    if (body.isEmpty()) {
      return;
    }
    Element paragraph = section.appendElement("p");
    paragraph.appendElement("strong").appendText(text.label(labelKey));
    paragraph.appendText(": ");
    GuideMarkdown.appendInline(paragraph, body);
  }

  private static void appendTitle(Element item, String title) {
    if (!title.isEmpty()) {
      GuideMarkdown.appendInline(item.appendElement("strong"), title);
    }
  }

  private static String string(JsonNode node, String field) {
    JsonNode value = node.path(field);
    return value.isString() ? value.stringValue().strip() : "";
  }

  private static List<String> strings(JsonNode node) {
    List<String> values = new ArrayList<>();
    for (JsonNode value : array(node)) {
      if (value.isString() && !value.stringValue().isBlank()) {
        values.add(value.stringValue().strip());
      }
    }
    return values;
  }

  private static List<JsonNode> array(JsonNode node) {
    List<JsonNode> values = new ArrayList<>();
    if (node.isArray()) {
      node.forEach(values::add);
    }
    return values;
  }
}
