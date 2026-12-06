package com.yris.core.users.moderation;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * 대조와 허용 예외 — 케이스 9 · 16~24 · 40 · 41 · 43 · 44.
 *
 * <p>목록은 픽스처로 주입한다. 실제 리소스 파일로 돌리면 케이스가 목록의 내용에 묶여, 낱말 하나를 더하거나 빼는 것만으로 판정 규칙 테스트가 깨진다. 실제 파일이
 * 올라오는지는 통합 케이스가 본다.
 */
class NicknameModeratorTest {

  private static final NicknameModerator MODERATOR = moderatorAllowing("바보온달");

  @Nested
  @DisplayName("통과")
  class Passes {

    @Test
    @DisplayName("걸리는 낱말이 없으면 통과하고 걸린 낱말·후보를 비워 준다")
    void passesCleanNickname() {
      assertThat(MODERATOR.check("아리스")).isEqualTo(new Verdict(false, null, null, null, false));
    }

    @Test
    @DisplayName("한영을 섞어 써도 걸리지 않으면 통과한다")
    void passesMixedScript() {
      assertThat(MODERATOR.check("아리스Aris").rejected()).isFalse();
      assertThat(MODERATOR.check("Alice").rejected()).isFalse();
      assertThat(MODERATOR.check("아리스Alice").rejected()).isFalse();
    }

    @Test
    @DisplayName("숫자를 섞어도 걸리지 않으면 통과한다")
    void passesNicknameWithDigits() {
      assertThat(MODERATOR.check("son1108").rejected()).isFalse();
      assertThat(MODERATOR.check("아리스2").rejected()).isFalse();
    }

    @Test
    @DisplayName("남는 글자가 없으면 통과한다 — 형식 위반은 요청 검증 몫이다")
    void passesWhenNothingRemains() {
      assertThat(MODERATOR.check("!!!").rejected()).isFalse();
    }

    @Test
    @DisplayName("낱자 자모만 넣으면 음절 축에 닿지 않아 통과한다")
    void passesBareJamo() {
      // 초성 축을 두지 않았다 — 음절에서 초성을 뽑아 대조하면 '부부'·'바비'가 함께 걸린다.
      assertThat(MODERATOR.check("ㅂㅂ").rejected()).isFalse();
    }
  }

  @Nested
  @DisplayName("차단")
  class Rejects {

    @Test
    @DisplayName("낱말 안에 품기만 해도 차단한다")
    void rejectsSubstring() {
      Verdict verdict = MODERATOR.check("바보짱");

      assertThat(verdict.rejected()).isTrue();
      assertThat(verdict.matchedWord()).isEqualTo("바보");
    }

    @Test
    @DisplayName("늘임으로 비튼 표기는 늘임 제거 후보에서 걸린다")
    void rejectsElongatedSpelling() {
      Verdict verdict = MODERATOR.check("바아아보");

      assertThat(verdict.rejected()).isTrue();
      assertThat(verdict.matchedCandidate()).isEqualTo("바보");
    }

    @Test
    @DisplayName("전각·기호로 비튼 영문도 소문자 원형으로 걸린다")
    void rejectsObfuscatedLatin() {
      assertThat(MODERATOR.check("BABO").matchedWord()).isEqualTo("babo");
      assertThat(MODERATOR.check("b@bo").matchedWord()).isEqualTo("babo");
    }

    @Test
    @DisplayName("숫자를 끼운 표기는 숫자를 지운 후보에서 걸린다")
    void rejectsDigitsInsertedBetweenLetters() {
      assertThat(MODERATOR.check("바2보").matchedCandidate()).isEqualTo("바보");
      assertThat(MODERATOR.check("시0발").matchedCandidate()).isEqualTo("시발");
    }

    @Test
    @DisplayName("글자 대신 쓴 숫자는 치환한 후보에서 걸린다")
    void rejectsDigitsStandingInForLetters() {
      assertThat(MODERATOR.check("b4b0").matchedWord()).isEqualTo("babo");
    }

    @Test
    @DisplayName("한글 옆의 l은 모음으로 읽혀 원형에 닿는다")
    void rejectsLetterElInHangulContext() {
      Verdict verdict = MODERATOR.check("시l발");

      assertThat(verdict.rejected()).isTrue();
      assertThat(verdict.matchedWord()).isEqualTo("시발");
      assertThat(verdict.matchedCandidate()).isEqualTo("시발");
    }
  }

  @Nested
  @DisplayName("허용 낱말 예외")
  class AllowedSpans {

    @Test
    @DisplayName("걸린 구간을 허용 낱말이 통째로 덮으면 무시한다")
    void ignoresCoveredHit() {
      assertThat(MODERATOR.check("바보온달").rejected()).isFalse();
    }

    @Test
    @DisplayName("허용 구간 밖의 걸림이 남으면 차단한다")
    void rejectsHitOutsideAllowedSpan() {
      Verdict verdict = MODERATOR.check("바보온달바보");

      assertThat(verdict.rejected()).isTrue();
      assertThat(verdict.matchedWord()).isEqualTo("바보");
    }

    @Test
    @DisplayName("부분만 겹치는 허용 낱말은 걸림을 덮지 못한다")
    void rejectsPartiallyOverlappingAllowWord() {
      // 겹치기만 해도 봐주면 허용 낱말을 앞뒤에 붙이는 것이 그대로 우회 수단이 된다.
      assertThat(moderatorAllowing("온달").check("바보온달").rejected()).isTrue();
    }
  }

  @Nested
  @DisplayName("자판 읽기 후보")
  class KeyboardReading {

    /** 자판 읽기 픽스처 — 두 음절 금칙어 셋, 한 음절 금칙어 하나, 허용 낱말 하나. */
    private final NicknameModerator moderator =
        new NicknameModerator(
            new ForbiddenWordList(List.of("씨발", "병신", "개새끼", "썅")),
            new ReservedWordList(List.of()),
            new AllowList(List.of("씨발점")));

    @Test
    @DisplayName("영문 자판으로 친 금칙어는 읽기 후보에서 걸리고 그 표시가 붙는다")
    void rejectsKeyboardTypedWord() {
      Verdict verdict = moderator.check("Tlqkf");

      assertThat(verdict)
          .isEqualTo(Verdict.rejectedByKeyboardReading("씨발", "씨발"))
          .extracting(Verdict::viaKeyboardReading)
          .isEqualTo(true);
      assertThat(moderator.check("qudtls").matchedWord()).isEqualTo("병신");
      assertThat(moderator.check("rotoRl").matchedWord()).isEqualTo("개새끼");
    }

    @Test
    @DisplayName("걸린 후보는 읽기 결과를 정규화한 문자열이다 — 로그만 보고 읽기에서 걸렸음을 안다")
    void matchedCandidateIsTheReading() {
      Verdict verdict = moderator.check("Tlqkfsus");

      assertThat(verdict.matchedWord()).isEqualTo("씨발");
      assertThat(verdict.matchedCandidate()).isEqualTo("씨발년");
      assertThat(verdict.viaKeyboardReading()).isTrue();
    }

    @Test
    @DisplayName("한글과 섞인 영문 구간도 읽어 대조한다 — 경계를 넘는 낱말도 걸린다")
    void rejectsAcrossHangulBoundary() {
      assertThat(moderator.check("개toRl").matchedCandidate()).isEqualTo("개새끼");
      assertThat(moderator.check("Tlqkf18").viaKeyboardReading()).isTrue();
    }

    @Test
    @DisplayName("읽기 후보도 원문과 같은 정규화를 지난다 — 늘임을 걷은 후보에서 걸린다")
    void readingGoesThroughSameNormalization() {
      // Tldlqkf → 씨이발: 늘임(이)을 걷어 낸 후보가 씨발이다. 읽기 결과 그대로는 걸리지 않는다.
      Verdict verdict = moderator.check("Tldlqkf");

      assertThat(verdict.rejected()).isTrue();
      assertThat(verdict.matchedCandidate()).isEqualTo("씨발");
    }

    @Test
    @DisplayName("읽기 후보에도 같은 허용 낱말 예외가 걸린다")
    void allowListCoversReading() {
      // Tlqkfwja → 씨발점
      assertThat(moderator.check("Tlqkfwja").rejected()).isFalse();
    }

    @Test
    @DisplayName("읽기 후보에서는 한 음절 금칙어를 세지 않는다 — 영어 단어 Tidal이 썅미로 걸리지 않는다")
    void ignoresOneSyllableHitsInReading() {
      assertThat(moderator.check("Tidal").rejected()).isFalse();
      assertThat(moderator.check("Tid").rejected()).isFalse();
    }

    @Test
    @DisplayName("원문 후보의 한 음절 금칙어는 그대로 센다")
    void countsOneSyllableHitsAsTyped() {
      Verdict verdict = moderator.check("썅놈");

      assertThat(verdict.rejected()).isTrue();
      assertThat(verdict.viaKeyboardReading()).isFalse();
    }

    @Test
    @DisplayName("원문과 읽기가 함께 걸리면 원문의 걸림으로 남는다")
    void asTypedHitWins() {
      Verdict verdict = moderator.check("병신Tlqkf");

      assertThat(verdict.matchedWord()).isEqualTo("병신");
      assertThat(verdict.viaKeyboardReading()).isFalse();
    }

    @Test
    @DisplayName("읽히지 않는 평범한 영어 닉네임은 통과한다")
    void passesPlainEnglish() {
      for (String nickname : List.of("Alice", "Dragon7", "Scunthorpe", "Shadow", "Andy")) {
        assertThat(moderator.check(nickname)).isEqualTo(Verdict.passed());
      }
    }
  }

  @Nested
  @DisplayName("예약어")
  class Reserved {

    /** 예약어 픽스처 — 서비스 이름·직함 둘, 금칙어 하나, 예약어를 품는 허용 낱말 하나. */
    private final NicknameModerator moderator =
        new NicknameModerator(
            new ForbiddenWordList(List.of("바보")),
            new ReservedWordList(List.of("yris", "운영자", "공식")),
            new AllowList(List.of("수학공식")));

    @Test
    @DisplayName("예약어를 품으면 차단이고 걸린 목록이 예약어다")
    void rejectsReservedWord() {
      assertThat(moderator.check("운영자짱"))
          .isEqualTo(Verdict.rejected(Verdict.MatchedList.RESERVED, "운영자", "운영자짱", false));
    }

    @ParameterizedTest(name = "[{index}] {0}")
    @ValueSource(
        strings = {
          "YRIS", "Yris", "yris", "y.r.i.s", "Y R I S", "yr1s", "YR15", "y2ris", "YrisFan"
        })
    @DisplayName("서비스 이름은 대소문자·기호·숫자 치환·숫자 끼우기를 정규화가 걷어 낸 뒤 걸린다")
    void rejectsServiceNameVariants(String nickname) {
      Verdict verdict = moderator.check(nickname);

      assertThat(verdict.matchedList()).isEqualTo(Verdict.MatchedList.RESERVED);
      assertThat(verdict.matchedWord()).isEqualTo("yris");
    }

    @Test
    @DisplayName("영문 자판으로 친 예약어도 읽기 후보에서 걸린다")
    void rejectsKeyboardTypedReservedWord() {
      // dnsdudwk → 운영자
      assertThat(moderator.check("dnsdudwk"))
          .isEqualTo(Verdict.rejected(Verdict.MatchedList.RESERVED, "운영자", "운영자", true));
    }

    @Test
    @DisplayName("허용 낱말 예외는 예약어에도 같은 규칙으로 걸린다")
    void allowListCoversReservedWord() {
      assertThat(moderator.check("수학공식").rejected()).isFalse();
      assertThat(moderator.check("공식계정").matchedList()).isEqualTo(Verdict.MatchedList.RESERVED);
    }

    @Test
    @DisplayName("금칙어와 예약어가 함께 걸리면 금칙어로 남는다")
    void forbiddenWordWins() {
      assertThat(moderator.check("운영자바보").matchedList()).isEqualTo(Verdict.MatchedList.FORBIDDEN);
    }
  }

  /** 픽스처 금칙어 {@code 바보}·{@code babo}·{@code 시발}에 허용 낱말만 갈아 끼운다. */
  private static NicknameModerator moderatorAllowing(String... allowWords) {
    return new NicknameModerator(
        new ForbiddenWordList(List.of("바보", "babo", "시발")),
        new ReservedWordList(List.of()),
        new AllowList(List.of(allowWords)));
  }
}
