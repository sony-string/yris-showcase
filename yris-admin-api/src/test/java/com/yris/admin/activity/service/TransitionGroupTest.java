package com.yris.admin.activity.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 전이 갈래 4개 — 슬러그와 조회 조건의 대응(SPEC-FDH-144-transitions §3 표). */
class TransitionGroupTest {

  @Test
  @DisplayName("슬러그 4값은 유일하고 되찾을 수 있다")
  void slugsRoundTrip() {
    List<String> slugs =
        Arrays.stream(TransitionGroup.values()).map(TransitionGroup::slug).toList();
    assertThat(slugs).containsExactly("human", "publish", "rollback", "pipeline");
    for (TransitionGroup group : TransitionGroup.values()) {
      assertThat(TransitionGroup.fromSlug(group.slug())).contains(group);
    }
    assertThat(TransitionGroup.fromSlug("foo")).isEmpty();
  }

  /** 갈래마다 두 축(행위자 종류·원인) 중 하나만 선다 — 둘 다 서면 「게시」가 파이프라인 행만 남기는 식으로 조용히 좁아진다. */
  @Test
  @DisplayName("사람·파이프라인은 행위자 축만, 게시·롤백은 원인 축만 세운다")
  void eachGroupRaisesExactlyOneAxis() {
    assertThat(TransitionGroup.HUMAN.actorKind()).isEqualTo(TransitionGroup.ActorKind.HUMAN);
    assertThat(TransitionGroup.HUMAN.cause()).isEmpty();
    assertThat(TransitionGroup.PIPELINE.actorKind()).isEqualTo(TransitionGroup.ActorKind.PIPELINE);
    assertThat(TransitionGroup.PIPELINE.cause()).isEmpty();
    assertThat(TransitionGroup.PUBLISH.actorKind()).isEqualTo(TransitionGroup.ActorKind.ANY);
    assertThat(TransitionGroup.PUBLISH.cause()).isEqualTo("publish");
    assertThat(TransitionGroup.ROLLBACK.actorKind()).isEqualTo(TransitionGroup.ActorKind.ANY);
    assertThat(TransitionGroup.ROLLBACK.cause()).isEqualTo("rollback");
  }
}
