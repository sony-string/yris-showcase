package com.yris.core.users.moderation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 목록 적재 — 케이스 25~29 · 45.
 *
 * <p>적재 실패를 예외로 두는 이유는 대조가 <b>조용히</b> 빗나가기 때문이다: 잡히지 않는 항목은 요청 시점에 아무 신호도 내지 않고, 목록에 넣었으니 막힌다고 믿는
 * 동안 그 표기가 그대로 저장된다. 기동에서 터뜨려야 배포 전에 보인다.
 */
class ModerationWordListTest {

  private static final String RESOURCE_BASE = "users/moderation/";

  @Test
  @DisplayName("항목을 입력과 같은 규칙으로 정규화해 올린다")
  void normalizesEntriesLikeInput() {
    // 목록과 입력이 같은 함수를 거치는 것이 대조의 전제다 — '바 보'로 적어도 '바보'로 올라간다.
    assertThat(NicknameNormalizer.loadWords(RESOURCE_BASE + "entry-normalization.txt"))
        .containsExactlyInAnyOrder("바보", "babo");
  }

  @Test
  @DisplayName("숫자가 든 항목은 숫자를 지우지 않고 치환만 해 올린다")
  void foldsDigitsInEntryWithoutStripping() {
    // 항목에서 숫자까지 지우면 '2012london'이 'london'으로 넓어져 평범한 이름을 대량으로 문다.
    assertThat(NicknameNormalizer.normalizeEntries(List.of("2012london")))
        .containsExactly("2oi2london");
  }

  @Test
  @DisplayName("주석 줄과 빈 줄을 버리고 같은 항목은 하나로 접는다")
  void dropsCommentsAndCollapsesDuplicates() {
    assertThat(NicknameNormalizer.loadWords(RESOURCE_BASE + "comments-and-duplicates.txt"))
        .containsExactly("바보");
  }

  @Test
  @DisplayName("정규화하면 남는 글자가 없는 항목은 기동을 실패시킨다")
  void rejectsEntryThatNormalizesToNothing() {
    assertThatThrownBy(() -> NicknameNormalizer.loadWords(RESOURCE_BASE + "empty-entry.txt"))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("!!!");
  }

  @Test
  @DisplayName("낱자 자모만 남는 항목은 기동을 실패시킨다")
  void rejectsJamoOnlyEntry() {
    // 닉네임에 낱자를 쓸 수 없으므로 이런 항목은 어떤 입력과도 만나지 못한다.
    assertThatThrownBy(() -> NicknameNormalizer.loadWords(RESOURCE_BASE + "jamo-only-entry.txt"))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("ㅂㅂ");
  }

  @Test
  @DisplayName("리소스가 없으면 기동을 실패시킨다")
  void rejectsMissingResource() {
    assertThatThrownBy(() -> NicknameNormalizer.loadWords(RESOURCE_BASE + "no-such-list.txt"))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("no-such-list.txt");
  }

  @Test
  @DisplayName("세 목록 모두 같은 적재 규칙을 쓴다")
  void allListsShareTheSameLoadingRule() {
    assertThat(new ForbiddenWordList(List.of("바 보", " ")).size()).isEqualTo(1);
    assertThat(new ReservedWordList(List.of("Y.R.I.S", "# 주석", "yris")).size()).isEqualTo(1);
    assertThat(new AllowList(List.of("바보온달", "# 주석")).size()).isEqualTo(1);
  }
}
