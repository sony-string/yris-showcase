package com.yris.admin.common.contract;

import static org.assertj.core.api.Assertions.assertThat;

import com.yris.admin.common.contract.SourceFactScope.Action;
import com.yris.admin.common.contract.SourceFactScope.Scope;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

/**
 * 원천 사실 교정의 범위 판정 — 목록의 대기 표시·쓰기의 교체·대기 명령 이름표가 이 판정 하나를 쓴다.
 *
 * <p>여기서 고정하는 것은 두 가지다. 교정값의 키 모양이 어느 범위로 읽히는가, 그리고 두 명령이 겹치는가의 표. 겹침이 넓으면 공존해야 할 명령이 교체로 사라지고, 좁으면
 * 같은 자리에 명령 둘이 쌓여 소화 순서가 결과를 정한다.
 */
class SourceFactScopeTest {

  private static final String TARGET =
      "{\"anime_id\": 21, \"boundary_n\": 6, \"lang\": \"en\", \"block_type\": \"timeline\"}";

  private final ObjectMapper objectMapper = new ObjectMapper();

  @Nested
  @DisplayName("읽어 낸다")
  class Parses {

    @Test
    @DisplayName("회차·경로·지문이 있는 고치기는 항목이고 대상 키의 블록·경계를 싣는다")
    void readsItemCorrection() {
      SourceFactScope scope =
          parse(
              "{\"fold_key\": \"21:timeline:a\", \"episode_ordinal\": 3, \"fact_path\": \"timeline.0\","
                  + " \"item_digest\": \"d1\", \"corrected_fields\": {\"title\": \"T\"}}");

      assertThat(scope.blockType()).isEqualTo("timeline");
      assertThat(scope.foldKey()).isEqualTo("21:timeline:a");
      assertThat(scope.episodeOrdinal()).isEqualTo(3);
      assertThat(scope.factPath()).isEqualTo("timeline.0");
      assertThat(scope.itemDigest()).isEqualTo("d1");
      assertThat(scope.targetBoundary()).isEqualTo(6);
      assertThat(scope.action()).isEqualTo(Action.CORRECT);
      assertThat(scope.scope()).isEqualTo(Scope.ITEM);
    }

    @Test
    @DisplayName("경로 없는 고치기는 사실 최상위 항목이다")
    void rootCorrectionIsItem() {
      SourceFactScope scope =
          parse("{\"fold_key\": \"k\", \"episode_ordinal\": 3, \"corrected_fields\": {}}");

      assertThat(scope.scope()).isEqualTo(Scope.ITEM);
      assertThat(scope.factPath()).isNull();
      assertThat(scope.path()).isEmpty();
    }

    @Test
    @DisplayName("회차가 있고 경로가 없는(또는 빈) 삭제는 회차 사실이다")
    void removalWithoutPathIsFact() {
      assertThat(parse("{\"fold_key\": \"k\", \"episode_ordinal\": 3, \"remove\": true}").scope())
          .isEqualTo(Scope.FACT);
      assertThat(
              parse(
                      "{\"fold_key\": \"k\", \"episode_ordinal\": 3, \"fact_path\": \"\","
                          + " \"remove\": true}")
                  .scope())
          .isEqualTo(Scope.FACT);
    }

    @Test
    @DisplayName("경로가 있는 삭제는 항목이다")
    void removalWithPathIsItem() {
      SourceFactScope scope =
          parse(
              "{\"fold_key\": \"k\", \"episode_ordinal\": 3, \"fact_path\": \"rows.1\","
                  + " \"item_digest\": \"d\", \"remove\": true}");

      assertThat(scope.action()).isEqualTo(Action.REMOVE);
      assertThat(scope.scope()).isEqualTo(Scope.ITEM);
    }

    /** 회차 없는 옛 고치기 명령도 대상 전체로 읽는다 — 그 명령은 소화 때 모든 회차의 같은 키에 닿는다. */
    @Test
    @DisplayName("회차가 없으면 삭제든 옛 고치기든 대상 전체다")
    void missingEpisodeIsSubject() {
      assertThat(parse("{\"fold_key\": \"k\", \"remove\": true}").scope()).isEqualTo(Scope.SUBJECT);
      assertThat(parse("{\"fold_key\": \"k\", \"corrected_fields\": {}}").scope())
          .isEqualTo(Scope.SUBJECT);
      assertThat(parse("{\"fold_key\": \"k\", \"episode_ordinal\": \"3\"}").scope())
          .as("문자열 회차는 회차가 아니다")
          .isEqualTo(Scope.SUBJECT);
    }

    @Test
    @DisplayName("원천 사실 교정이 아니거나 읽지 못하면 비어 있다")
    void emptyWhenNotSourceCorrection() {
      assertThat(
              SourceFactScope.parse(objectMapper, "block_regen", TARGET, "{\"fold_key\": \"k\"}"))
          .isEmpty();
      assertThat(SourceFactScope.parse(objectMapper, "delta_correct", TARGET, null)).isEmpty();
      assertThat(SourceFactScope.parse(objectMapper, "delta_correct", TARGET, "{broken")).isEmpty();
      assertThat(SourceFactScope.parse(objectMapper, "delta_correct", TARGET, "{}")).isEmpty();
      assertThat(
              SourceFactScope.parse(objectMapper, "delta_correct", TARGET, "{\"fold_key\": \"\"}"))
          .isEmpty();
      assertThat(SourceFactScope.parse(objectMapper, "delta_correct", TARGET, "{\"fold_key\": 3}"))
          .isEmpty();
    }

    @Test
    @DisplayName("대상 키가 깨져도 교정값만으로 읽고 블록·경계는 비운다")
    void readsWithoutTargetKey() {
      SourceFactScope scope =
          SourceFactScope.parse(
                  objectMapper, "delta_correct", "\"21:6:en:timeline\"", "{\"fold_key\": \"k\"}")
              .orElseThrow();

      assertThat(scope.blockType()).isNull();
      assertThat(scope.targetBoundary()).isNull();
    }
  }

  @Nested
  @DisplayName("겹친다")
  class Overlaps {

    @Test
    @DisplayName("블록이 다르면 무엇이든 겹치지 않는다")
    void differentBlockNeverOverlaps() {
      SourceFactScope timeline = parse("{\"fold_key\": \"k\", \"remove\": true}");
      SourceFactScope other =
          SourceFactScope.parse(
                  objectMapper,
                  "delta_correct",
                  "{\"block_type\": \"music\", \"boundary_n\": 6}",
                  "{\"fold_key\": \"k\", \"remove\": true}")
              .orElseThrow();

      assertThat(timeline.overlaps(other, true)).isFalse();
    }

    @Test
    @DisplayName("대상 전체는 같은 키이거나 같은 대표 묶음이면 회차와 무관하게 겹친다")
    void subjectOverlapsByKeyOrGroup() {
      SourceFactScope subject = parse("{\"fold_key\": \"a\", \"remove\": true}");
      SourceFactScope itemOfA = item("a", 9, "timeline.0", null);
      SourceFactScope itemOfB = item("b", 2, "timeline.0", null);

      assertThat(subject.overlaps(itemOfA, false)).isTrue();
      assertThat(itemOfA.overlaps(subject, false)).isTrue();
      assertThat(subject.overlaps(itemOfB, false)).isFalse();
      assertThat(subject.overlaps(itemOfB, true)).as("합쳐진 인물의 원래 키").isTrue();
    }

    @Test
    @DisplayName("대상 전체가 아니면 키와 회차가 같아야 한다")
    void requiresSameKeyAndEpisode() {
      assertThat(fact("a", 3).overlaps(fact("a", 4), true)).isFalse();
      assertThat(fact("a", 3).overlaps(fact("b", 3), true)).isFalse();
      assertThat(fact("a", 3).overlaps(fact("a", 3), false)).isTrue();
    }

    @Test
    @DisplayName("회차 사실 삭제는 같은 사실의 어떤 항목과도 겹친다 — 최상위 고치기 포함")
    void factRemovalCoversEveryItem() {
      assertThat(fact("a", 3).overlaps(item("a", 3, "rows.1", "d"), false)).isTrue();
      assertThat(root("a", 3).overlaps(fact("a", 3), false)).isTrue();
    }

    @Test
    @DisplayName("고치기끼리는 같은 원소일 때만 — 둘 다 지문이 있으면 지문으로, 아니면 경로로")
    void correctionsOverlapOnSameElement() {
      assertThat(item("a", 3, "rows.0", "d1").overlaps(item("a", 3, "rows.0", "d1"), false))
          .isTrue();
      assertThat(item("a", 3, "rows.0", "d1").overlaps(item("a", 3, "rows.1", "d1"), false))
          .as("원소가 옮겨 가도 지문이 같으면 같은 원소")
          .isTrue();
      assertThat(item("a", 3, "rows.0", "d1").overlaps(item("a", 3, "rows.0", "d2"), false))
          .isFalse();
      assertThat(item("a", 3, "rows.0", null).overlaps(item("a", 3, "rows.0", "d2"), false))
          .as("지문 없는 옛 명령은 경로로")
          .isTrue();
      assertThat(item("a", 3, "rows.0", "d1").overlaps(item("a", 3, "rows.0.cells.1", "d3"), false))
          .as("고치기는 하위 경로를 덮지 않는다")
          .isFalse();
    }

    /** 같은 값의 원소가 한 배열에 둘이면 지문이 같다 — 그 지문으로는 어느 사본인지 가를 수 없다. */
    @Test
    @DisplayName("지문이 같아도 사실 안에 그 지문이 여럿이면 경로로 견주고, 하나뿐이면 지문으로 견준다")
    void duplicatedDigestFallsBackToPath() {
      SourceFactScope removal = removal("a", 3, "rows.1", "d1");
      SourceFactScope correction = item("a", 3, "rows.0", "d1");

      assertThat(correction.overlaps(removal, false, Set.of("d1"))).isFalse();
      assertThat(removal.overlaps(correction, false, Set.of("d1"))).isFalse();
      assertThat(correction.overlaps(item("a", 3, "rows.0", "d1"), false, Set.of("d1"))).isTrue();
      assertThat(correction.overlaps(removal, false, Set.of("d9"))).isTrue();
      assertThat(correction.overlaps(removal, false)).isTrue();
    }

    @Test
    @DisplayName("삭제는 같은 원소와 그 하위 경로에 닿는다")
    void removalCoversSubPaths() {
      SourceFactScope removal = removal("a", 3, "rows.0", "d1");

      assertThat(removal.overlaps(item("a", 3, "rows.0.cells.1", "d3"), false)).isTrue();
      assertThat(item("a", 3, "rows.0.cells.1", "d3").overlaps(removal, false)).isTrue();
      assertThat(removal.overlaps(item("a", 3, "rows.01", "d4"), false))
          .as("마디 경계에서만 하위다")
          .isFalse();
      assertThat(removal.overlaps(item("a", 3, "rows.1", "d5"), false)).isFalse();
    }

    @Test
    @DisplayName("루트·항목 공존 — 루트 고치기와 항목 고치기·항목 삭제는 공존, 루트끼리는 교체, 회차 사실 삭제는 루트도 덮는다")
    void rootAndItemCoexist() {
      assertThat(root("a", 3).overlaps(item("a", 3, "rows.0", "d1"), false)).isFalse();
      assertThat(removal("a", 3, "rows.0", "d1").overlaps(root("a", 3), false)).isFalse();
      assertThat(root("a", 3).overlaps(root("a", 3), false)).isTrue();
      assertThat(root("a", 3).overlaps(fact("a", 3), false)).isTrue();
    }
  }

  private SourceFactScope parse(String correction) {
    return SourceFactScope.parse(objectMapper, "delta_correct", TARGET, correction).orElseThrow();
  }

  private SourceFactScope item(String key, int episode, String path, String digest) {
    return parse(
        "{\"fold_key\": \"%s\", \"episode_ordinal\": %d, \"fact_path\": \"%s\"%s,"
                .formatted(
                    key,
                    episode,
                    path,
                    digest == null ? "" : ", \"item_digest\": \"" + digest + "\"")
            + " \"corrected_fields\": {}}");
  }

  private SourceFactScope removal(String key, int episode, String path, String digest) {
    return parse(
        "{\"fold_key\": \"%s\", \"episode_ordinal\": %d, \"fact_path\": \"%s\", \"item_digest\": \"%s\","
                .formatted(key, episode, path, digest)
            + " \"remove\": true}");
  }

  private SourceFactScope root(String key, int episode) {
    return parse(
        "{\"fold_key\": \"%s\", \"episode_ordinal\": %d, \"corrected_fields\": {}}"
            .formatted(key, episode));
  }

  private SourceFactScope fact(String key, int episode) {
    return parse(
        "{\"fold_key\": \"%s\", \"episode_ordinal\": %d, \"remove\": true}"
            .formatted(key, episode));
  }
}
