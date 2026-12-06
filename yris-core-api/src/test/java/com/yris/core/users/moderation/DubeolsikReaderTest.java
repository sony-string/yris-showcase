package com.yris.core.users.moderation;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * 자판 읽기 — 영문 자판 상태로 친 한글을 두벌식 배열과 입력기 조립 규칙으로 되읽는다.
 *
 * <p>읽기의 정답은 「한국어 입력기에서 같은 키를 쳤을 때 화면에 나오는 글자」다. 그래서 기대값을 사람이 손으로 쳐 본 결과로 적는다 — 산식으로 기대값을 만들면 구현과
 * 같은 실수를 테스트가 함께 한다.
 */
class DubeolsikReaderTest {

  @Nested
  @DisplayName("읽기 — 사용자가 확정한 예시")
  class ConfirmedExamples {

    @ParameterizedTest(name = "[{index}] {0} → {1}")
    @CsvSource({
      "Tlqkf, 씨발",
      "Tlqkfsus, 씨발년",
      "qudtls, 병신",
      "rotoRl, 개새끼",
      "dkssud, 안녕",
      "dlfrdj, 읽어",
      "ghkd, 황"
    })
    void readsConfirmedExamples(String typed, String reading) {
      assertThat(DubeolsikReader.read(typed)).contains(reading);
    }
  }

  @Nested
  @DisplayName("키 배열과 대문자")
  class Keys {

    @ParameterizedTest(name = "[{index}] {0} → {1}")
    @CsvSource({"Rk, 까", "Ek, 따", "Qk, 빠", "Tk, 싸", "Wk, 짜", "dO, 얘", "dP, 예"})
    @DisplayName("Shift가 다른 낱자를 내는 일곱 키는 쌍자음·ㅒ·ㅖ로 읽는다")
    void shiftedKeysReadAsDoubles(String typed, String reading) {
      assertThat(DubeolsikReader.read(typed)).contains(reading);
    }

    @Test
    @DisplayName("그 밖의 대문자는 소문자와 같다")
    void otherCapitalsReadAsLowercase() {
      assertThat(DubeolsikReader.read("DKSSUD")).contains("안녕");
      assertThat(DubeolsikReader.read("Dkssud")).contains("안녕");
    }

    @Test
    @DisplayName("Shift 키라도 소문자로 치면 홑자음·ㅐ·ㅔ다")
    void lowercaseShiftKeysAreSingles() {
      assertThat(DubeolsikReader.read("tlqkf")).contains("시발");
      assertThat(DubeolsikReader.read("do")).contains("애");
    }

    @Test
    @DisplayName("스물여섯 키가 두벌식 표준 배열의 낱자다")
    void layoutIsStandardDubeolsik() {
      assertThat(DubeolsikReader.keystrokesOf("qwertyuiopasdfghjklzxcvbnm"))
          .isEqualTo("ㅂㅈㄷㄱㅅㅛㅕㅑㅐㅔㅁㄴㅇㄹㅎㅗㅓㅏㅣㅋㅌㅊㅍㅠㅜㅡ");
      assertThat(DubeolsikReader.keystrokesOf("QWERTOP")).isEqualTo("ㅃㅉㄸㄲㅆㅒㅖ");
    }
  }

  @Nested
  @DisplayName("입력기 조립 규칙")
  class Composition {

    @ParameterizedTest(name = "[{index}] {0} → {1}")
    @CsvSource({
      "dlfr, 읽",
      "dlfrdj, 읽어",
      "dlfrj, 일거",
      "rkqt, 값",
      "rkqtdl, 값이",
      "aksgdl, 많이",
      "tkfa, 삶",
      "dksw, 앉",
      "dlfrdmf, 읽을"
    })
    @DisplayName("겹받침은 뒤에 자음이 오면 받침으로 남고, 모음이 오면 뒤 자음만 다음 음절로 넘어간다")
    void compoundFinals(String typed, String reading) {
      assertThat(DubeolsikReader.read(typed)).contains(reading);
    }

    @ParameterizedTest(name = "[{index}] {0} → {1}")
    @CsvSource({
      "ghkd, 황",
      "dho, 왜",
      "dhl, 외",
      "dnj, 워",
      "dnp, 웨",
      "dnl, 위",
      "dml, 의",
      "rhksfl, 관리"
    })
    @DisplayName("붙여 친 두 모음은 겹모음이 된다")
    void compoundMedials(String typed, String reading) {
      assertThat(DubeolsikReader.read(typed)).contains(reading);
    }

    @Test
    @DisplayName("받침은 다음 모음의 초성으로 넘어간다 — 쌍자음 받침은 통째로 넘어간다")
    void finalCarriesToNextSyllable() {
      assertThat(DubeolsikReader.read("dkdl")).contains("아이");
      assertThat(DubeolsikReader.read("dlTek")).contains("있다");
      assertThat(DubeolsikReader.read("skRk")).contains("나까");
    }

    @Test
    @DisplayName("받침이 될 수 없는 ㄸ·ㅃ·ㅉ는 다음 음절의 초성이 된다")
    void doublesThatCannotBeFinals() {
      assertThat(JamoComposer.composeKeystrokes("ㅇㅏㄸ")).isEqualTo("아ㄸ");
      assertThat(JamoComposer.composeKeystrokes("ㅇㅏㅃㅏ")).isEqualTo("아빠");
      assertThat(JamoComposer.composeKeystrokes("ㅇㅏㄲ")).isEqualTo("앆");
    }

    @Test
    @DisplayName("음절이 되지 못한 낱자는 낱자로 남는다")
    void leavesUncomposableJamo() {
      assertThat(JamoComposer.composeKeystrokes("ㅏㅇㅏ")).isEqualTo("ㅏ아");
      assertThat(JamoComposer.composeKeystrokes("ㄱㄱㅏ")).isEqualTo("ㄱ가");
      assertThat(JamoComposer.composeKeystrokes("ㅎㅁㅡㄷ")).isEqualTo("ㅎ믇");
    }

    @Test
    @DisplayName("낱자가 아닌 글자는 조립 중인 음절을 끊고 그대로 지나간다")
    void otherCharactersBreakComposition() {
      assertThat(JamoComposer.composeKeystrokes("ㄱㅏ1ㄴㅏ")).isEqualTo("가1나");
      assertThat(JamoComposer.composeKeystrokes("ㄱㅏㄴ1ㅏ")).isEqualTo("간1ㅏ");
    }
  }

  @Nested
  @DisplayName("섞인 문자열")
  class Mixed {

    @Test
    @DisplayName("영문 구간만 읽고 한글·숫자는 그대로 둔다")
    void readsOnlyLatinRuns() {
      assertThat(DubeolsikReader.read("개toRl")).contains("개새끼");
      assertThat(DubeolsikReader.read("Tlqkf18")).contains("씨발18");
      assertThat(DubeolsikReader.read("18Tlqkf놈")).contains("18씨발놈");
    }

    @Test
    @DisplayName("숫자·한글은 구간의 경계다 — 경계를 넘어 음절을 잇지 않는다")
    void boundariesAreHard() {
      // 입력기도 숫자를 치면 조립을 끊는다: r·1·k는 ㄱ 1 ㅏ 이지 가가 아니다.
      assertThat(DubeolsikReader.read("r1k")).isEmpty();
      assertThat(DubeolsikReader.read("가s")).isEmpty();
    }

    @Test
    @DisplayName("구간마다 따로 가린다 — 온전히 읽히는 구간만 바꾸고 나머지 구간은 원문으로 둔다")
    void eachRunIsJudgedAlone() {
      assertThat(DubeolsikReader.read("Tlqkf7Alice")).contains("씨발7Alice");
      assertThat(DubeolsikReader.read("Alice7Tlqkf")).contains("Alice7씨발");
    }

    @ParameterizedTest(name = "[{index}] \"{0}\"")
    @ValueSource(strings = {"아리스", "1234", "", "아리스2026"})
    @DisplayName("영문 구간이 없으면 읽기가 없다")
    void noLatinNoReading(String text) {
      assertThat(DubeolsikReader.read(text)).isEmpty();
    }
  }

  @Nested
  @DisplayName("온전하지 않은 열 거르기")
  class IncompleteRuns {

    @ParameterizedTest(name = "[{index}] {0}")
    @ValueSource(
        strings = {
          "hello",
          "game",
          "Dragon",
          "Alice",
          "Scunthorpe",
          "Naruto",
          "KING",
          "a",
          "rr",
          "kdk",
          "dkE",
          "imTlqkf"
        })
    @DisplayName("조립하고 낱자가 하나라도 남는 구간은 읽지 않는다 — 대부분의 영어 단어가 여기서 걸러진다")
    void dropsRunsWithLeftoverJamo(String text) {
      assertThat(DubeolsikReader.read(text)).isEmpty();
    }

    @Test
    @DisplayName("영어 단어라도 온전히 음절로 합쳐지면 읽힌다 — 이것을 걸러 내는 것은 대조 규칙과 AI 지시문 몫이다")
    void someEnglishWordsStillRead() {
      assertThat(DubeolsikReader.read("Shadow")).contains("놈앶");
      assertThat(DubeolsikReader.read("Tidal")).contains("썅미");
      assertThat(DubeolsikReader.read("tidal")).contains("샹미");
    }
  }
}
