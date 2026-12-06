package com.yris.core.inquiry.service;

import java.util.List;

/**
 * 폼 정의의 필드 하나 — FE 가 무엇을 어떤 입력으로 그릴지 정하는 전부다.
 *
 * <p>{@code kind}가 FE 코드에 남는 유일한 결합이라 값을 늘리는 일은 FE 변경을 부른다. 반대로 카테고리·필수 여부·선택지는 이 정의가 실어 내리므로 FE 를
 * 고치지 않고 바뀐다.
 *
 * @param wireFields 이 필드가 본문에서 차지하는 속성 이름들. 대개 필드 이름 하나지만 회차 선택처럼 한 입력이 세 값을 보내는 경우가 있어 목록이다 — 요청
 *     변형과 폼 정의가 어긋나지 않는지 대조하는 기준이 된다
 */
public record FormFieldSpec(
    String name,
    String kind,
    boolean required,
    Integer maxLength,
    List<String> options,
    List<String> wireFields) {

  /** 신고 유형 — 유저 리포트 카테고리 축. */
  public static final List<String> REPORT_TYPES =
      List.of("fact-error", "spoiler", "omission", "expression-translation", "other");

  /**
   * 목차 항목 = 가이드 블록 계약값 10종.
   *
   * <p>순서는 가이드 화면의 블록 순서다 — 신고 화면의 목차 선택지가 읽던 화면과 같은 차례로 서야 사용자가 「그 블록」을 짚는다. 어휘의 원천은 생성 파이프라인의 렌더
   * 계약이고 이 목록은 그 사본이다.
   */
  public static final List<String> BLOCK_TYPES =
      List.of(
          "episode-summary",
          "character-graph",
          "season-summary",
          "clue-board",
          "timeline",
          "music-releases",
          "world-memo",
          "battle-record",
          "deduction-board",
          "ability-table");

  public static FormFieldSpec text(String name, boolean required, int maxLength) {
    return new FormFieldSpec(name, "text", required, maxLength, null, List.of(name));
  }

  public static FormFieldSpec textarea(String name, boolean required, int maxLength) {
    return new FormFieldSpec(name, "textarea", required, maxLength, null, List.of(name));
  }

  public static FormFieldSpec email(String name, boolean required, int maxLength) {
    return new FormFieldSpec(name, "email", required, maxLength, null, List.of(name));
  }

  public static FormFieldSpec select(String name, boolean required, List<String> options) {
    return new FormFieldSpec(name, "select", required, null, options, List.of(name));
  }

  /** 작품·시즌·회차를 한 입력으로 고른다 — 본문에는 세 값으로 실린다. */
  public static FormFieldSpec episode() {
    return new FormFieldSpec(
        "episode",
        "episode",
        true,
        null,
        null,
        List.of("animeId", "seasonNumber", "episodeNumber"));
  }

  /** 화면 없는 필드 — 신고자가 보던 표시 언어를 FE 가 그대로 싣는다. */
  public static FormFieldSpec displayLanguage() {
    return new FormFieldSpec("lang", "display-language", false, null, null, List.of("lang"));
  }

  /**
   * 화면 없는 함정 — 사람에게는 보이지 않고 봇만 채운다.
   *
   * <p><b>계약에 나가는 종류 이름은 {@code hidden} 이다.</b> 화면이 이 칸으로 해야 할 일이 「보이지 않게 그린다」이고 그것이 이름이 말해야 하는
   * 전부다. {@code honeypot} 을 그대로 내보내면 폼 정의를 한 번 받아 보는 것만으로 어느 칸이 함정인지 읽힌다 — 그 한 줄을 없애자고 화면 코드를 읽거나
   * 정의와 화면을 대조하는 수고까지 막을 수는 없지만, 공짜로 알려 줄 이유도 없다.
   *
   * <p>{@code required=false}인 것은 화면 표시 규칙이다(사람이 채울 자리가 아니다). 값이 비어 있어야 한다는 규칙은 서버가 따로 본다.
   */
  public static FormFieldSpec honeypot() {
    return new FormFieldSpec("extra", "hidden", false, null, null, List.of("extra"));
  }
}
