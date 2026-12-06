package com.yris.core.users.moderation;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/**
 * 정규화 6단계 — 케이스 1~15 · 40~42.
 *
 * <p>단계별 입출력을 직접 본다. 최종 판정만 보면 어느 단계가 잡았는지 알 수 없어, 한 단계를 망가뜨려도 다른 단계가 우연히 덮으면 초록이 유지된다.
 */
class NicknameNormalizerTest {

  /** 조합 자모(U+1100 블록)로 친 {@code 바} — macOS NFD 경로 등으로 들어온다. */
  private static final String CONJOINING_BA = "바";

  private static final String ZERO_WIDTH_SPACE = "​";

  @Nested
  @DisplayName("S1 NFKC")
  class Compatibility {

    @Test
    @DisplayName("전각 영문을 반각으로 펴고 소문자로 접는다")
    void unfoldsFullWidthLatin() {
      assertThat(NicknameNormalizer.nfkcKeepingHangul("ＢＡＢＯ")).isEqualTo("BABO");
      assertThat(NicknameNormalizer.candidates("ＢＡＢＯ")).containsExactly("babo");
    }

    @Test
    @DisplayName("한글 구간은 NFKC에 넘기지 않아 자모가 조합 자모로 바뀌지 않는다")
    void keepsHangulOutOfNfkc() {
      // 한글을 통째로 NFKC에 넘기면 인접한 초성+중성만 몰래 합쳐져, 사이에 기호가 낀 표기와
      // 안 낀 표기가 서로 다른 형태로 갈린다.
      assertThat(NicknameNormalizer.nfkcKeepingHangul("ㅂ.ㅏ보")).isEqualTo("ㅂ.ㅏ보");
      assertThat(NicknameNormalizer.candidates("ㅂ.ㅏ보")).containsExactly("바보");
    }

    @Test
    @DisplayName("조합 자모로 들어오면 호환 자모로 되돌려 합성 경로에 태운다")
    void rewritesConjoiningJamoToCompatibility() {
      assertThat(NicknameNormalizer.nfkcKeepingHangul(CONJOINING_BA + "보")).isEqualTo("ㅂㅏ보");
      assertThat(NicknameNormalizer.candidates(CONJOINING_BA + "보")).containsExactly("바보");
    }
  }

  @Nested
  @DisplayName("S2 소문자 접기")
  class CaseFolding {

    @Test
    @DisplayName("대소문자를 섞어 써도 소문자 한 벌이 된다")
    void foldsToLowerCase() {
      assertThat(NicknameNormalizer.candidates("BaBo")).containsExactly("babo");
    }
  }

  @Nested
  @DisplayName("S3 유사 글자 치환")
  class Confusables {

    @Test
    @DisplayName("숫자·기호를 대응 영문으로 바꾼다")
    void foldsDigitsAndSymbols() {
      assertThat(ConfusableMap.fold("b@bo")).isEqualTo("babo");
      assertThat(ConfusableMap.fold("b0b0")).isEqualTo("bobo");
    }

    @Test
    @DisplayName("한글 옆의 1은 모음 ㅣ가 된다")
    void foldsDigitOneToVowelBesideHangul() {
      assertThat(ConfusableMap.fold("ㅅ1발")).isEqualTo("ㅅㅣ발");
    }

    @Test
    @DisplayName("비한글 문맥의 1은 영문 i가 된다")
    void foldsDigitOneToLatinOutsideHangul() {
      assertThat(ConfusableMap.fold("s1s")).isEqualTo("sis");
    }

    @Test
    @DisplayName("숫자가 있으면 치환한 문자열과 숫자를 지운 문자열에서 각각 후보를 만든다")
    void addsDigitFreeCandidates() {
      // 글자 대신 쓴 숫자는 치환이, 끼워 넣은 숫자는 지우기가 원형에 닿게 한다.
      assertThat(NicknameNormalizer.candidates("바2보")).containsExactlyInAnyOrder("바2보", "바보");
      assertThat(NicknameNormalizer.candidates("시0발")).containsExactlyInAnyOrder("시o발", "시발");
    }

    @Test
    @DisplayName("한글 옆의 l은 모음 ㅣ가 되어 늘임 제거로 원형에 닿는다")
    void foldsLetterElToVowelBesideHangul() {
      // 기호는 요청 검증이 먼저 막아, 저장 경로에서 치환표가 닿는 것은 숫자와 l이다.
      assertThat(ConfusableMap.fold("시l발")).isEqualTo("시ㅣ발");
      assertThat(NicknameNormalizer.candidates("시l발")).contains("시발");
    }

    @Test
    @DisplayName("영문 안의 l은 그대로 둔다")
    void keepsLetterElInsideLatin() {
      assertThat(ConfusableMap.fold("alice")).isEqualTo("alice");
      assertThat(NicknameNormalizer.candidates("Alice")).containsExactly("alice");
      assertThat(NicknameNormalizer.candidates("아리스Alice")).containsExactly("아리스alice");
    }

    @Test
    @DisplayName("키릴 동형 글자는 치환하지 않고 잡음 제거가 지운다")
    void leavesCyrillicLookalikesToNoiseRemoval() {
      // 치환표를 늘려도 잡는 것은 같다 — 허용 문자 집합 밖이라 S4가 어차피 지운다.
      String cyrillicA = "а";
      assertThat(ConfusableMap.fold("b" + cyrillicA + "bo")).isEqualTo("b" + cyrillicA + "bo");
      assertThat(NicknameNormalizer.candidates("b" + cyrillicA + "bo"))
          .containsExactlyInAnyOrder("bbo", "bo");
    }
  }

  @Nested
  @DisplayName("S4 잡음 제거")
  class NoiseRemoval {

    @Test
    @DisplayName("공백·구두점·제로폭·이모지를 지운다")
    void stripsSeparators() {
      assertThat(NicknameNormalizer.candidates("바.보")).containsExactly("바보");
      assertThat(NicknameNormalizer.candidates("바 보")).containsExactly("바보");
      assertThat(NicknameNormalizer.candidates("바" + ZERO_WIDTH_SPACE + "보")).containsExactly("바보");
      assertThat(NicknameNormalizer.candidates("바🙂보")).containsExactly("바보");
    }

    @Test
    @DisplayName("기호만 남으면 후보가 없다 — 형식 위반은 요청 검증 몫이다")
    void yieldsNoCandidateWhenNothingRemains() {
      assertThat(NicknameNormalizer.stripNoise("!!!")).isEmpty();
      assertThat(NicknameNormalizer.candidates("!!!")).isEmpty();
    }
  }

  @Nested
  @DisplayName("S5 후보 생성")
  class Candidates {

    @Test
    @DisplayName("같은 글자가 이어지면 접은 후보를 함께 만든다")
    void addsCollapsedCandidate() {
      assertThat(NicknameNormalizer.candidates("바보보")).containsExactlyInAnyOrder("바보보", "바보");
    }

    @Test
    @DisplayName("늘임까지 지운 후보를 따로 만든다 — 반복 축약만으로는 원형에 닿지 못한다")
    void addsElongationFreeCandidate() {
      assertThat(NicknameNormalizer.candidates("바아아보"))
          .containsExactlyInAnyOrder("바아아보", "바아보", "바보");
    }

    @Test
    @DisplayName("정상 중복은 원문 후보로 살아남는다")
    void keepsOriginalForLegitimateRepetition() {
      assertThat(NicknameNormalizer.candidates("빵빵이")).containsExactlyInAnyOrder("빵빵이", "빵이");
    }
  }

  @Nested
  @DisplayName("S6 자모 합성")
  class Composition {

    @Test
    @DisplayName("낱자 초성+중성을 음절로 합친다")
    void composesInitialAndMedial() {
      assertThat(JamoComposer.compose("ㅂㅏ보")).isEqualTo("바보");
      assertThat(JamoComposer.compose("ㅂㅏㅂㅗ")).isEqualTo("바보");
    }

    @Test
    @DisplayName("다음 글자가 모음이면 그 자음은 종성이 아니라 다음 초성이다")
    void decidesFinalByNextCharacter() {
      assertThat(JamoComposer.compose("ㅂㅏㄹㄱㅗ")).isEqualTo("발고");
      assertThat(JamoComposer.compose("ㅂㅏㄹㅗ")).isEqualTo("바로");
    }

    @Test
    @DisplayName("합성할 수 없는 낱자는 그대로 남긴다")
    void keepsUncomposableJamo() {
      assertThat(JamoComposer.compose("ㅏ보")).isEqualTo("ㅏ보");
      assertThat(JamoComposer.compose("ㅂㄸ")).isEqualTo("ㅂㄸ");
    }
  }
}
