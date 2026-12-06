package com.yris.core.seo.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.yris.core.common.Language;
import com.yris.core.guide.dto.interdomain.result.EpisodeDisplayNumbersResult;
import java.util.Map;
import org.jsoup.nodes.Element;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

/**
 * 블록을 글로 옮기기 — 블록 종류마다 옮기는 칸, 마크다운, 모양이 어긋난 view, 모르는 블록.
 *
 * <p>view는 웹 스키마({@code src/schemas/blocks/index.ts})의 모양을 줄여 쓴다.
 */
class GuideBlockHtmlTest {

  private final ObjectMapper objectMapper = JsonMapper.builder().build();

  @Test
  @DisplayName("회차별 요약은 회차 제목·줄거리·요약 항목을 옮기고 마크다운을 푼다")
  void episodeSummary() {
    Element section =
        render(
            Language.KO,
            "episode-summary",
            """
            {"epNum":1,"epTitle":"모험의 끝","synopsisText":"첫 문단\\n둘째 줄\\n\\n- 항목 하나\\n- **항목** 둘",
             "summaryBase":[{"title":"결성","description":"*네 사람*이 모인다."}]}
            """);

    assertThat(section.selectFirst("p > strong").text()).isEqualTo("모험의 끝");
    Element twoLines = section.select("p").get(1);
    assertThat(twoLines.text()).isEqualTo("첫 문단 둘째 줄");
    assertThat(twoLines.select("br")).hasSize(1);
    assertThat(section.select("ul").first().select("li").eachText())
        .containsExactly("항목 하나", "항목 둘");
    assertThat(section.select("li strong").eachText()).contains("항목", "결성");
    assertThat(section.select("em").eachText()).containsExactly("네 사람");
  }

  @Test
  @DisplayName("인물 관계도는 이름(별칭)·소속·설명·세부 설명·관계를 옮기고 이미지·색·좌표는 버린다")
  void characterGraph() {
    Element section =
        render(
            Language.KO,
            "character-graph",
            """
            {"animeTitle":"t","seasonId":1,"episodeId":1,"episodeAbsolute":1,
             "characters":[{"name":"프리렌","alias":"장송의 프리렌","image":"/c/f.png","color":"#aabbcc","x":0.1,"y":0.2,
               "groupTag":["용사 일행"],"description":"엘프 마법사.",
               "subDescription":[{"title":"취미","content":"마법 수집"}],
               "relations":[{"characterName":"힘멜","tag":["동료","그리움"],"description":"옛 동료."}]}],
             "relationType":[],"relationLine":[]}
            """);

    assertThat(section.selectFirst("h3").text()).isEqualTo("프리렌 (장송의 프리렌)");
    assertThat(section.text())
        .contains("용사 일행", "엘프 마법사.", "취미", "마법 수집", "힘멜 (동료, 그리움)", "옛 동료.")
        .doesNotContain("/c/f.png", "#aabbcc");
  }

  @Test
  @DisplayName("타임라인 항목에는 시즌·회차 이름을 붙인다")
  void timeline() {
    Element section =
        render(
            Language.EN,
            "timeline",
            """
            {"seasonId":1,"episodeId":1,"episodeAbsolute":14,
             "timeline":[{"title":"Departure","seasonNumber":2,"episodeNumber":3,"description":"They leave."}]}
            """);

    assertThat(section.selectFirst("li").text())
        .isEqualTo("Departure (Season 2 Episode 3) They leave.");
  }

  /** SPEC-FDH-371-api 케이스 20 — payload는 시즌 안 번호(S2E3)를 싣고, 항목 회차는 표시 번호로 적는다. */
  @Test
  @DisplayName("시즌 2 시작 번호가 0이면 S2E3 항목은 「시즌 2 2화」로 적는다")
  void timelineUsesDisplayNumber() {
    Element section = new Element("section");
    new GuideBlockHtml(
            GuidePageText.of(Language.KO), new EpisodeDisplayNumbersResult(Map.of(2, Map.of(3, 2))))
        .append(
            section,
            "timeline",
            objectMapper.readTree(
                """
                {"timeline":[{"title":"출발","seasonNumber":2,"episodeNumber":3,"description":"떠난다."}]}
                """));

    assertThat(section.selectFirst("li").text()).isEqualTo("출발 (시즌 2 2화) 떠난다.");
  }

  @Test
  @DisplayName("전투 기록은 칸 이름을 붙이고, 끝나지 않은 전투는 진행 중으로 적는다")
  void battleRecord() {
    Element section =
        render(
            Language.KO,
            "battle-record",
            """
            {"note":"","battle":[{"startEp":3,"endEp":null,"title":"북부 전투","titleSub":"마족 습격","place":"북부 고원",
              "cause":"마족의 공격","sidesLabel":"",
              "sides":[{"name":"용사 일행","forces":[{"role":"전위","members":["힘멜","아이젠"]}]}],
              "result":"","aftermath":["마을 재건"]}]}
            """);

    assertThat(section.selectFirst("h3").text()).isEqualTo("북부 전투");
    assertThat(section.text())
        .contains("마족 습격 · 3화~ (진행 중)", "장소: 북부 고원", "발단: 마족의 공격", "교전 세력")
        .contains("용사 일행 — 전위: 힘멜, 아이젠", "영향", "마을 재건")
        .doesNotContain("결과:");
  }

  @Test
  @DisplayName("증거/추론 보드는 있는 열만 칸 이름과 함께 옮긴다")
  void deductionBoard() {
    Element section =
        render(
            Language.EN,
            "deduction-board",
            """
            {"columns":{"fact":[{"title":"A door was open"}],"evidence":[],
             "suspicion":[{"title":"The butler","detail":"Was nearby."}]}}
            """);

    assertThat(section.select("h3").eachText()).containsExactly("Facts", "Suspicions");
    assertThat(section.text()).contains("A door was open", "The butler", "Was nearby.");
  }

  @Test
  @DisplayName("능력 정리는 사용자·능력·설명 표로 옮긴다")
  void abilityTable() {
    Element section =
        render(
            Language.KO,
            "ability-table",
            """
            {"rows":[{"user":"프리렌","ability":"졸트라크","description":"관통 마법"}]}
            """);

    assertThat(section.select("th").eachText()).containsExactly("사용자", "능력", "설명");
    assertThat(section.select("td").eachText()).containsExactly("프리렌", "졸트라크", "관통 마법");
  }

  @Test
  @DisplayName("삽입곡은 제목·종류만 옮기고 링크는 넣지 않는다")
  void musicReleases() {
    Element section =
        render(
            Language.KO,
            "music-releases",
            """
            {"seasonId":1,"episodeId":1,"episodeAbsolute":1,
             "music":[{"title":"용사","type":"OP","youtubeLink":"https://youtu.be/x","spotifyLink":"https://open.spotify.com/x"}]}
            """);

    assertThat(section.select("li").eachText()).containsExactly("용사 (OP)");
    assertThat(section.select("a")).isEmpty();
  }

  @Test
  @DisplayName("가림 표기와 본문에 섞인 HTML은 글자 그대로 남는다")
  void keepsMasksAndHtmlAsText() {
    Element section =
        render(
            Language.KO,
            "world-memo",
            """
            {"seasonId":1,"episodeId":1,"episodeAbsolute":1,
             "worldMemo":[{"title":"마왕","description":"[???](으)로 불린다 <script>alert(1)</script> ~~의 거인"}]}
            """);

    assertThat(section.text()).contains("[???](으)로 불린다 <script>alert(1)</script> ~~의 거인");
    assertThat(section.select("script, a, s, del")).isEmpty();
  }

  @Test
  @DisplayName("칸이 빠지거나 종류가 달라도 그 칸만 건너뛴다")
  void toleratesShapeDrift() {
    Element section =
        render(
            Language.KO,
            "season-summary",
            """
            {"season":[{"seasonNum":1,"summaryTitle":42,"startEpNum":1,"endEpNum":12}, "not an object"]}
            """);

    assertThat(section.selectFirst("h3").text()).isEqualTo("시즌 1");
    assertThat(section.text()).contains("1~12화");
  }

  @Test
  @DisplayName("모르는 블록은 view 안의 글을 문단으로 옮기고 주소·색 코드 같은 기계 값은 버린다")
  void unknownBlock() {
    Element section =
        render(
            Language.KO,
            "future-block",
            """
            {"heading":"새 블록 제목","items":[{"body":"본문 글","image":"https://asset/x.png","color":"#123456","key":"abc_1"}]}
            """);

    assertThat(section.select("p").eachText()).containsExactly("새 블록 제목", "본문 글");
  }

  private Element render(Language language, String type, String viewJson) {
    Element section = new Element("section");
    new GuideBlockHtml(GuidePageText.of(language), EpisodeDisplayNumbersResult.empty())
        .append(section, type, objectMapper.readTree(viewJson));
    return section;
  }
}
