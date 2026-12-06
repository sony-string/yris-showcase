package com.yris.core.seo.service;

import com.yris.core.common.Language;
import java.util.List;
import java.util.Map;

/**
 * 가이드 페이지 첫 HTML의 문구 — 웹 화면과 같은 글이어야 한다.
 *
 * <p>원문은 yris-core-web {@code src/locales/{ko,en}.json}이다. 제목·설명({@code meta.guide.*})·사이트
 * 이름({@code meta.siteName})·블록 이름({@code guide.block.*})·출처({@code footer.guideSources})를 웹에서 바꾸면
 * 여기도 같이 바꾼다 — 갈리면 검색 결과의 제목과 앱이 띄운 탭 제목이 다르다.
 *
 * @param siteName 제목 꼬리의 사이트 이름
 * @param animeListName 작품 목록 화면 이름
 * @param blockNames 블록 종류별 이름
 * @param labels 블록 안 칸 이름(웹 {@code guide.battle.*}·{@code guide.deduction.*}·{@code
 *     guide.ability.*})
 * @param sources 출처 문장 — 글과 링크 조각을 순서대로 잇는다
 */
record GuidePageText(
    Language language,
    String siteName,
    String animeListName,
    String previousEpisode,
    String nextEpisode,
    Map<String, String> blockNames,
    Map<String, String> labels,
    List<SourcePiece> sources) {

  private static final String FANDOM_URL = "https://www.fandom.com";

  static GuidePageText of(Language language) {
    return switch (language) {
      case KO ->
          new GuidePageText(
              language,
              "Yris(이리스)",
              "작품 목록",
              "이전 회차",
              "다음 회차",
              Map.ofEntries(
                  Map.entry("episode-summary", "회차별 요약"),
                  Map.entry("character-graph", "인물 관계도"),
                  Map.entry("season-summary", "시즌별 요약"),
                  Map.entry("clue-board", "단서 정리"),
                  Map.entry("timeline", "최근 타임라인"),
                  Map.entry("music-releases", "삽입곡 정리"),
                  Map.entry("world-memo", "세계관 메모"),
                  Map.entry("battle-record", "전투 기록"),
                  Map.entry("deduction-board", "증거/추론 보드"),
                  Map.entry("ability-table", "능력 정리")),
              Map.ofEntries(
                  Map.entry("battle.place", "장소"),
                  Map.entry("battle.cause", "발단"),
                  Map.entry("battle.sides", "교전 세력"),
                  Map.entry("battle.result", "결과"),
                  Map.entry("battle.aftermath", "영향"),
                  Map.entry("battle.ongoing", "진행 중"),
                  Map.entry("deduction.fact", "사실"),
                  Map.entry("deduction.evidence", "증거"),
                  Map.entry("deduction.inference", "추론"),
                  Map.entry("deduction.suspicion", "의심"),
                  Map.entry("ability.user", "사용자"),
                  Map.entry("ability.ability", "능력"),
                  Map.entry("ability.description", "설명")),
              List.of(
                  SourcePiece.text("가이드 일부는 "),
                  SourcePiece.link("Fandom", FANDOM_URL),
                  SourcePiece.text("과 "),
                  SourcePiece.link("위키백과", "https://ko.wikipedia.org"),
                  SourcePiece.text(" 문서를 바탕으로 작성했으며, 그 부분은 "),
                  SourcePiece.link(
                      "CC BY-SA", "https://creativecommons.org/licenses/by-sa/4.0/deed.ko"),
                  SourcePiece.text(" 라이선스를 따릅니다.")));
      case EN ->
          new GuidePageText(
              language,
              "Yris",
              "Anime",
              "Previous episode",
              "Next episode",
              Map.ofEntries(
                  Map.entry("episode-summary", "Episode Summary"),
                  Map.entry("character-graph", "Character Graph"),
                  Map.entry("season-summary", "Season Summary"),
                  Map.entry("clue-board", "Clue Board"),
                  Map.entry("timeline", "Recent Timeline"),
                  Map.entry("music-releases", "Music Releases"),
                  Map.entry("world-memo", "World Memo"),
                  Map.entry("battle-record", "Battle Record"),
                  Map.entry("deduction-board", "Deduction Board"),
                  Map.entry("ability-table", "Ability Table")),
              Map.ofEntries(
                  Map.entry("battle.place", "Location"),
                  Map.entry("battle.cause", "Trigger"),
                  Map.entry("battle.sides", "Sides"),
                  Map.entry("battle.result", "Outcome"),
                  Map.entry("battle.aftermath", "Aftermath"),
                  Map.entry("battle.ongoing", "Ongoing"),
                  Map.entry("deduction.fact", "Facts"),
                  Map.entry("deduction.evidence", "Evidence"),
                  Map.entry("deduction.inference", "Inferences"),
                  Map.entry("deduction.suspicion", "Suspicions"),
                  Map.entry("ability.user", "User"),
                  Map.entry("ability.ability", "Ability"),
                  Map.entry("ability.description", "Description")),
              List.of(
                  SourcePiece.text("Parts of guides are based on documents from "),
                  SourcePiece.link("Fandom", FANDOM_URL),
                  SourcePiece.text(" and the "),
                  SourcePiece.link("Korean Wikipedia", "https://ko.wikipedia.org"),
                  SourcePiece.text(" and are subject to the "),
                  SourcePiece.link("CC BY-SA", "https://creativecommons.org/licenses/by-sa/4.0/"),
                  SourcePiece.text(" license.")));
    };
  }

  /**
   * 회차 이름 — 두 번째 시즌부터 시즌을 붙인다(웹 {@code meta.guide.episodeLabel}·{@code seasonEpisodeLabel}).
   *
   * @param episode 표시 번호 — 시즌 안 번호가 아니다(부르는 쪽이 표시 번호 표로 바꿔 넘긴다, SPEC-FDH-371-api)
   */
  String episodeLabel(int season, int episode) {
    return switch (language) {
      case KO -> season > 1 ? "시즌 %d %d화".formatted(season, episode) : "%d화".formatted(episode);
      case EN ->
          season > 1
              ? "Season %d Episode %d".formatted(season, episode)
              : "Episode %d".formatted(episode);
    };
  }

  /** 화면 제목 — 사이트 이름을 붙이기 전(웹 {@code meta.guide.title}). */
  String title(String animeTitle, String episodeLabel) {
    return switch (language) {
      case KO -> "%s %s 요약·등장인물 (스포일러 없음)".formatted(animeTitle, episodeLabel);
      case EN -> "%s %s Recap & Characters (Spoiler-Free)".formatted(animeTitle, episodeLabel);
    };
  }

  /** 문서 제목 — 웹이 탭 제목에 붙이는 꼬리까지. */
  String documentTitle(String title) {
    return title + " | " + siteName;
  }

  /** 화면 설명(웹 {@code meta.guide.description}). */
  String description(String animeTitle, String episodeLabel) {
    return switch (language) {
      case KO ->
          "%s %s까지 본 사람을 위한 인물·줄거리 정리예요. 다음 화 스포일러 없이 지금까지의 흐름만 담았어요."
              .formatted(animeTitle, episodeLabel);
      case EN ->
          "Spoiler-free episode guide for %s: recap and characters up to %s — nothing past this episode."
              .formatted(animeTitle, episodeLabel);
    };
  }

  /** 회차 범위 — 시즌 안의 회차 번호로 센다. */
  String episodeRange(int start, int end) {
    return switch (language) {
      case KO -> start == end ? "%d화".formatted(start) : "%d~%d화".formatted(start, end);
      case EN ->
          start == end ? "Episode %d".formatted(start) : "Episodes %d–%d".formatted(start, end);
    };
  }

  /** 끝나지 않은 회차 범위 — 시작 회차만 있다. */
  String openEpisodeRange(int start) {
    return switch (language) {
      case KO -> "%d화~ (%s)".formatted(start, label("battle.ongoing"));
      case EN -> "Episode %d– (%s)".formatted(start, label("battle.ongoing"));
    };
  }

  /** 시즌 이름. */
  String seasonName(int season) {
    return switch (language) {
      case KO -> "시즌 %d".formatted(season);
      case EN -> "Season %d".formatted(season);
    };
  }

  /** 칸 이름. */
  String label(String key) {
    return labels.getOrDefault(key, key);
  }

  /** 블록 이름 — 모르는 종류는 종류 값을 그대로 쓴다. */
  String blockName(String type) {
    return blockNames.getOrDefault(type, type);
  }

  /** 공유 미리보기 언어 표기. */
  String ogLocale() {
    return switch (language) {
      case KO -> "ko_KR";
      case EN -> "en_US";
    };
  }

  /**
   * 출처 문장의 한 조각.
   *
   * @param href 링크면 주소, 글이면 null
   */
  record SourcePiece(String text, String href) {

    static SourcePiece text(String text) {
      return new SourcePiece(text, null);
    }

    static SourcePiece link(String text, String href) {
      return new SourcePiece(text, href);
    }
  }
}
