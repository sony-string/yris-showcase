package com.yris.cowatch.chat.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * 대조 규칙 — SPEC-FDH-240-cleanbot-api §3.1, U 케이스 1~19. 고정 목록으로 판정기를 직접 만든다.
 */
class ProfanityJudgeTest {

  private static final ProfanityJudge JUDGE =
      new ProfanityJudge(
          ProfanityWordList.parse(
              List.of("시발", "ㅅㅂ", "병신", "존나", "미친", "fuck", "shit", "ass", "son of a bitch", "🖕")),
          ProfanityWordList.parse(List.of("보지")),
          ProfanityWordList.parse(List.of("시발점", "시발역")));

  @Test
  @DisplayName("1 — 금칙어가 없으면 통과다")
  void passesCleanText() {
    assertThat(JUDGE.judge("안녕하세요 반가워요")).isEqualTo(ModerationStatus.CLEAN);
  }

  @Test
  @DisplayName("2 — 한글 항목이 들어 있으면 가린다")
  void catchesHangulEntry() {
    assertThat(JUDGE.judge("아 시발")).isEqualTo(ModerationStatus.PROFANITY);
  }

  @ParameterizedTest(name = "{0}")
  @ValueSource(strings = {"시.발", "시1발", "시x발", "시👍발"})
  @DisplayName("3 — 기호·숫자·라틴·이모지를 끼워도 가린다")
  void catchesInsertions(String text) {
    assertThat(JUDGE.judge(text)).isEqualTo(ModerationStatus.PROFANITY);
  }

  @ParameterizedTest(name = "{0}")
  @ValueSource(strings = {"시 발", "병 신"})
  @DisplayName("4 — 한 글자 어절이 이어지면 붙여 본다")
  void joinsSingleLetterWords(String text) {
    assertThat(JUDGE.judge(text)).isEqualTo(ModerationStatus.PROFANITY);
  }

  @ParameterizedTest(name = "{0}")
  @ValueSource(strings = {"택시 발견했어", "다음 시 발표 언제야", "꽃병 신상"})
  @DisplayName("5 — 어절 경계를 넘어 붙이지 않는다")
  void keepsWordBoundaries(String text) {
    assertThat(JUDGE.judge(text)).isEqualTo(ModerationStatus.CLEAN);
  }

  @ParameterizedTest(name = "{0}")
  @ValueSource(strings = {"ㅅㅣ발", "시이이발"})
  @DisplayName("6 — 낱자로 풀어 쓰거나 늘여 써도 가린다")
  void catchesJamoAndElongation(String text) {
    assertThat(JUDGE.judge(text)).isEqualTo(ModerationStatus.PROFANITY);
  }

  @Test
  @DisplayName("7 — 초성 항목을 가린다")
  void catchesInitials() {
    assertThat(JUDGE.judge("ㅅㅂ 진짜")).isEqualTo(ModerationStatus.PROFANITY);
  }

  @ParameterizedTest(name = "{0}")
  @ValueSource(strings = {"시발점에서 만나", "시발역"})
  @DisplayName("8 — 예외 단어가 금칙어 출현을 덮으면 통과다")
  void passesExceptionWords(String text) {
    assertThat(JUDGE.judge(text)).isEqualTo(ModerationStatus.CLEAN);
  }

  @Test
  @DisplayName("9 — 예외 단어와 금칙어가 함께 있으면 가린다")
  void catchesProfanityBesideException() {
    assertThat(JUDGE.judge("시발점 가자 시발")).isEqualTo(ModerationStatus.PROFANITY);
  }

  @Test
  @DisplayName("10 — 첫머리 전용 항목은 어절 첫머리에서 가린다")
  void catchesHeadOnlyAtStart() {
    assertThat(JUDGE.judge("보지년들")).isEqualTo(ModerationStatus.PROFANITY);
  }

  @ParameterizedTest(name = "{0}")
  @ValueSource(strings = {"후보지만", "쳐다보지 않지"})
  @DisplayName("10 — 첫머리 전용 항목은 어절 가운데에서 가리지 않는다")
  void passesHeadOnlyInside(String text) {
    assertThat(JUDGE.judge(text)).isEqualTo(ModerationStatus.CLEAN);
  }

  @ParameterizedTest(name = "{0}")
  @ValueSource(strings = {"first class", "pass me", "this hit hard", "Matsushita"})
  @DisplayName("11 — 라틴 항목은 단어 단위로 대조한다")
  void matchesLatinByWord(String text) {
    assertThat(JUDGE.judge(text)).isEqualTo(ModerationStatus.CLEAN);
  }

  @ParameterizedTest(name = "{0}")
  @ValueSource(strings = {"FUCK", "Ｆｕｃｋ", "sh1t", "f u c k", "f.u.c.k"})
  @DisplayName("12 — 대소문자·전각·숫자 치환·띄어 쓰기·기호 삽입을 되돌려 가린다")
  void catchesLatinVariants(String text) {
    assertThat(JUDGE.judge(text)).isEqualTo(ModerationStatus.PROFANITY);
  }

  @Test
  @DisplayName("13 — 여러 단어 항목은 어절을 넘어 같은 순서로 이어진 단어 열로 찾는다")
  void catchesLatinPhrase() {
    assertThat(JUDGE.judge("you son of a bitch")).isEqualTo(ModerationStatus.PROFANITY);
    assertThat(JUDGE.judge("son of a gun")).isEqualTo(ModerationStatus.CLEAN);
  }

  @ParameterizedTest(name = "{0}")
  @ValueSource(strings = {"lol 병신", "ㅋㅋ fuck"})
  @DisplayName("14 — 한글과 라틴을 섞어 쓴 메시지도 가린다")
  void catchesMixedScripts(String text) {
    assertThat(JUDGE.judge(text)).isEqualTo(ModerationStatus.PROFANITY);
  }

  @Test
  @DisplayName("15 — 기호 항목은 본문에 그대로 들어 있으면 가린다")
  void catchesSymbolEntry() {
    assertThat(JUDGE.judge("이거나 먹어 🖕")).isEqualTo(ModerationStatus.PROFANITY);
  }

  @Test
  @DisplayName("16 — 비속 강조어를 가린다")
  void catchesIntensifier() {
    assertThat(JUDGE.judge("존나 웃기네")).isEqualTo(ModerationStatus.PROFANITY);
  }

  @Test
  @DisplayName("17 — 섞인 항목을 버린 목록은 짧은 조각으로 정상 문장을 가리지 않는다")
  void droppedEntriesDoNotShrink() {
    ProfanityJudge judge =
        new ProfanityJudge(
            ProfanityWordList.load("moderation/fixture/mixed.txt"),
            ProfanityWordList.parse(List.of()),
            ProfanityWordList.parse(List.of()));

    assertThat(judge.judge("새로운 시즌")).isEqualTo(ModerationStatus.CLEAN);
  }

  @Test
  @DisplayName("18 — 버려진 예외 8시발은 금칙어를 덮지 않는다")
  void droppedExceptionDoesNotCover() {
    ProfanityJudge judge =
        new ProfanityJudge(
            ProfanityWordList.parse(List.of("시발")),
            ProfanityWordList.parse(List.of()),
            ProfanityWordList.parse(List.of("8시발")));

    assertThat(judge.judge("아 시발")).isEqualTo(ModerationStatus.PROFANITY);
  }

  @Test
  @DisplayName("19 — 금칙어 항목이 0개면 판정기를 만들지 않는다")
  void refusesEmptyList() {
    assertThatThrownBy(
            () ->
                new ProfanityJudge(
                    ProfanityWordList.parse(List.of("# 주석만")),
                    ProfanityWordList.parse(List.of()),
                    ProfanityWordList.parse(List.of("시발점"))))
        .isInstanceOf(IllegalStateException.class);
  }
}
