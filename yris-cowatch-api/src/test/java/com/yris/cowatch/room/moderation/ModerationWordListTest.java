package com.yris.cowatch.room.moderation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 목록 적재.
 *
 * <p>적재 실패를 예외로 두는 이유는 대조가 <b>조용히</b> 빗나가기 때문이다: 잡히지 않는 항목은 요청 시점에 아무 신호도 내지 않고, 목록에 넣었으니 막힌다고 믿는
 * 동안 그 표기가 그대로 저장된다. 기동에서 터뜨려야 배포 전에 보인다.
 */
class ModerationWordListTest {

  private static final String RESOURCE_BASE = "room/moderation/";

  @Test
  @DisplayName("항목을 입력과 같은 규칙으로 정규화해 올린다")
  void normalizesEntriesLikeInput() {
    // 목록과 입력이 같은 함수를 거치는 것이 대조의 전제다 — '바 보'로 적어도 '바보'로 올라간다.
    assertThat(RoomTitleNormalizer.loadWords(RESOURCE_BASE + "entry-normalization.txt"))
        .containsExactlyInAnyOrder("바보", "babo");
  }

  @Test
  @DisplayName("주석 줄과 빈 줄을 버리고 같은 항목은 하나로 접는다")
  void dropsCommentsAndCollapsesDuplicates() {
    assertThat(RoomTitleNormalizer.loadWords(RESOURCE_BASE + "comments-and-duplicates.txt"))
        .containsExactly("바보");
  }

  @Test
  @DisplayName("정규화하면 남는 글자가 없는 항목은 기동을 실패시킨다")
  void rejectsEntryThatNormalizesToNothing() {
    assertThatThrownBy(() -> RoomTitleNormalizer.loadWords(RESOURCE_BASE + "empty-entry.txt"))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("!!!");
  }

  @Test
  @DisplayName("낱자 자모만 남는 항목은 기동을 실패시킨다")
  void rejectsJamoOnlyEntry() {
    // 옮겨 온 목록 규칙은 낱자만 남는 항목을 받지 않는다.
    assertThatThrownBy(() -> RoomTitleNormalizer.loadWords(RESOURCE_BASE + "jamo-only-entry.txt"))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("ㅂㅂ");
  }

  @Test
  @DisplayName("리소스가 없으면 기동을 실패시킨다")
  void rejectsMissingResource() {
    assertThatThrownBy(() -> RoomTitleNormalizer.loadWords(RESOURCE_BASE + "no-such-list.txt"))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("no-such-list.txt");
  }

  @Test
  @DisplayName("두 목록 모두 같은 적재 규칙을 쓴다")
  void bothListsShareTheSameLoadingRule() {
    assertThat(new ForbiddenWordList(List.of("바 보", " ")).size()).isEqualTo(1);
    assertThat(new AllowList(List.of("바보온달", "# 주석")).size()).isEqualTo(1);
  }
}
