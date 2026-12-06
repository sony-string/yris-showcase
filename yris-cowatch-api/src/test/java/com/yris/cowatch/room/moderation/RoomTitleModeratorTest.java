package com.yris.cowatch.room.moderation;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/**
 * 대조와 허용 예외.
 *
 * <p>목록은 픽스처로 주입한다. 실제 리소스 파일로 돌리면 케이스가 목록의 내용에 묶여, 낱말 하나를 더하거나 빼는 것만으로 판정 규칙 테스트가 깨진다. 실제 파일이
 * 올라오는지는 통합 케이스가 본다.
 */
class RoomTitleModeratorTest {

  private static final RoomTitleModerator MODERATOR = moderatorAllowing("바보온달");

  @Nested
  @DisplayName("통과")
  class Passes {

    @Test
    @DisplayName("걸리는 낱말이 없으면 통과하고 걸린 낱말·후보를 비워 준다")
    void passesCleanTitle() {
      assertThat(MODERATOR.check("3기 정주행")).isEqualTo(new Verdict(false, null, null));
    }

    @Test
    @DisplayName("한영을 섞어 써도 걸리지 않으면 통과한다")
    void passesMixedScript() {
      assertThat(MODERATOR.check("아리스Aris").rejected()).isFalse();
      assertThat(MODERATOR.check("Alice").rejected()).isFalse();
      assertThat(MODERATOR.check("아리스Alice").rejected()).isFalse();
    }

    @Test
    @DisplayName("숫자를 글자로 바꾸지 않아 숫자를 섞은 변형은 걸리지 않는다")
    void passesDigitVariant() {
      // 방제는 숫자를 허용해, 숫자를 바꾸면 연도·회차가 걸린다. 숫자를 섞은 욕설 변형이 통과하는 것은 받아들인다.
      assertThat(MODERATOR.check("시1발").rejected()).isFalse();
      assertThat(MODERATOR.check("b4bo").rejected()).isFalse();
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

  /** 픽스처 금칙어 {@code 바보}·{@code babo}·{@code 시발}에 허용 낱말만 갈아 끼운다. */
  private static RoomTitleModerator moderatorAllowing(String... allowWords) {
    return new RoomTitleModerator(
        new ForbiddenWordList(List.of("바보", "babo", "시발")), new AllowList(List.of(allowWords)));
  }
}
