package com.yris.admin.character.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.yris.admin.character.dto.interdomain.command.EnqueueCharacterDecisionCommand;
import com.yris.admin.character.exception.CharacterException;
import com.yris.admin.character.service.CharacterDecisionValidator.CharacterDecision;
import com.yris.admin.common.exception.ErrorCode;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * 결정 적재 본문 검사 — 계약을 부르기 전에 갈라야 하는 위반과, 통과한 본문이 계약 인자로 바뀌는 모양(SPEC-FDH-355-identity-api §3.2).
 *
 * <p>계약 인자의 키 이름은 계약 표기 그대로라 여기서 문자 단위로 고정한다. 그 인자가 실제 계약에서 받아들여지는지는 통합 시험이 본다.
 */
class CharacterDecisionValidatorTest {

  private static final long ANIME = 18L;
  private static final String EMILIA = "18:character:emilia";
  private static final String SATELLA = "18:character:satella";

  @Nested
  @DisplayName("유형별 계약 인자")
  class ContractArguments {

    @Test
    @DisplayName("묶기는 {entity_id} · {into}를 싣는다")
    void merge() {
      assertThat(validate(command("entity_merge").entityId(SATELLA).into(EMILIA)))
          .isEqualTo(
              new CharacterDecision(
                  "entity_merge", Map.of("entity_id", SATELLA), Map.of("into", EMILIA), "사유"));
    }

    @Test
    @DisplayName("풀기·지정 해제는 교정값이 없다")
    void releases() {
      assertThat(validate(command("entity_unmerge").entityId(SATELLA)))
          .isEqualTo(
              new CharacterDecision("entity_unmerge", Map.of("entity_id", SATELLA), null, "사유"));
      assertThat(validate(command("cast_designate_clear").entityId(EMILIA)))
          .isEqualTo(
              new CharacterDecision(
                  "cast_designate_clear", Map.of("entity_id", EMILIA), null, "사유"));
    }

    @Test
    @DisplayName("출연 지정은 {cast_id}를 싣는다 — 「해당 없음」도 같은 칸이다")
    void designate() {
      assertThat(validate(command("cast_designate").entityId(EMILIA).castId("none")))
          .isEqualTo(
              new CharacterDecision(
                  "cast_designate", Map.of("entity_id", EMILIA), Map.of("cast_id", "none"), "사유"));
    }

    @Test
    @DisplayName("나누기는 {entity_id} · {from_episode}를 싣고, 나누기 해제는 교정값이 없다")
    void split() {
      assertThat(validate(command("entity_split").entityId(SATELLA).fromEpisode(14)))
          .isEqualTo(
              new CharacterDecision(
                  "entity_split", Map.of("entity_id", SATELLA), Map.of("from_episode", 14), "사유"));
      assertThat(validate(command("entity_split_clear").entityId(SATELLA)))
          .isEqualTo(
              new CharacterDecision(
                  "entity_split_clear", Map.of("entity_id", SATELLA), null, "사유"));
    }

    /** 2화 하한은 계약이 형태 위반으로 거절한다 — 같은 규칙을 여기 두 벌로 두지 않는다. */
    @Test
    @DisplayName("나누기 기준 회차는 하한을 보지 않고 계약에 넘긴다")
    void passesSplitEpisodeThrough() {
      assertThat(validate(command("entity_split").entityId(SATELLA).fromEpisode(1)).correction())
          .isEqualTo(Map.of("from_episode", 1));
    }

    /** 초상 대상 키의 작품 번호는 경로에서 온다 — 계약이 숫자로 받는다. */
    @Test
    @DisplayName("초상 공개 회차는 {anime_id, cast_id}와 회차 또는 안 보임을 싣는다")
    void portraitReveal() {
      assertThat(validate(command("portrait_reveal").castId("88572").revealFrom(1)))
          .isEqualTo(
              new CharacterDecision(
                  "portrait_reveal",
                  Map.of("anime_id", ANIME, "cast_id", "88572"),
                  Map.of("reveal_from", 1),
                  "사유"));
      assertThat(validate(command("portrait_reveal").castId("88572").hidden(true)).correction())
          .isEqualTo(Map.of("hidden", true));
      assertThat(validate(command("portrait_reveal_clear").castId("88572")))
          .isEqualTo(
              new CharacterDecision(
                  "portrait_reveal_clear",
                  Map.of("anime_id", ANIME, "cast_id", "88572"),
                  null,
                  "사유"));
    }

    /** 둘 다 실린 교정값은 계약이 형태 위반으로 거절한다 — 같은 규칙을 여기 두 벌로 두지 않는다. */
    @Test
    @DisplayName("회차와 안 보임이 함께 오면 둘 다 넘겨 계약이 판정하게 한다")
    void passesBothRevealFieldsThrough() {
      assertThat(
              validate(command("portrait_reveal").castId("88572").revealFrom(3).hidden(false))
                  .correction())
          .isEqualTo(Map.of("reveal_from", 3, "hidden", false));
    }

    @Test
    @DisplayName("사유는 앞뒤 공백을 걷어 싣는다")
    void stripsReason() {
      assertThat(
              validate(command("entity_unmerge").entityId(SATELLA).reason("  1~3화 가명 \n")).reason())
          .isEqualTo("1~3화 가명");
    }
  }

  @Nested
  @DisplayName("계약을 부르기 전의 거절")
  class Rejections {

    /** 케이스 7. */
    @ParameterizedTest(name = "사유 [{0}]")
    @NullAndEmptySource
    @ValueSource(strings = {"  ", "\t\n"})
    @DisplayName("사유가 비었거나 공백뿐이면 거절한다")
    void rejectsBlankReason(String reason) {
      assertRejected(command("entity_unmerge").entityId(SATELLA).reason(reason), "reason");
    }

    /** 케이스 8 — 다른 작품의 엔티티는 요청 자체가 틀린 것이다. */
    @Test
    @DisplayName("경로 작품의 인물이 아닌 엔티티는 거절한다 — 묶을 대상도 마찬가지다")
    void rejectsForeignEntity() {
      assertRejected(
          command("entity_unmerge").entityId("21:character:luffy"), "21:character:luffy");
      assertRejected(command("cast_designate").entityId("18:term:marines").castId("1"), "entityId");
      assertRejected(command("entity_merge").entityId(SATELLA).into("21:character:luffy"), "into");
      assertRejected(command("entity_unmerge").entityId("180:character:emilia"), "entityId");
    }

    /** 케이스 9 — 잘못 고른 유형에 실린 값이 조용히 버려지면 의도와 다른 결정이 적재된다. */
    @Test
    @DisplayName("유형에 없는 필드가 실리면 거절한다")
    void rejectsFieldOutsideType() {
      assertRejected(command("entity_unmerge").entityId(SATELLA).into(EMILIA), "into");
      assertRejected(command("cast_designate_clear").entityId(EMILIA).castId("88572"), "castId");
      assertRejected(command("portrait_reveal_clear").castId("88572").hidden(true), "hidden");
      assertRejected(
          command("entity_merge").entityId(SATELLA).into(EMILIA).revealFrom(1), "revealFrom");
      assertRejected(
          command("entity_split").entityId(SATELLA).fromEpisode(14).into(EMILIA), "into");
      assertRejected(
          command("entity_split_clear").entityId(SATELLA).fromEpisode(14), "fromEpisode");
      assertRejected(command("entity_unmerge").entityId(SATELLA).fromEpisode(14), "fromEpisode");
    }

    @Test
    @DisplayName("어느 유형의 표에도 없는 필드가 실리면 거절한다")
    void rejectsUnknownField() {
      assertRejected(
          command("entity_unmerge").entityId(SATELLA).unknown(Set.of("actorName")), "actorName");
    }

    @Test
    @DisplayName("유형별 필수 값이 없으면 어느 항목인지 말하며 거절한다")
    void rejectsMissingRequiredField() {
      assertRejected(command("entity_merge").entityId(SATELLA), "into is required");
      assertRejected(command("entity_unmerge"), "entityId is required");
      assertRejected(command("cast_designate").entityId(EMILIA).castId(" "), "castId is required");
      assertRejected(command("portrait_reveal_clear"), "castId is required");
      assertRejected(command("portrait_reveal").castId("88572"), "revealFrom");
      assertRejected(command("portrait_reveal").castId("88572").hidden(false), "hidden: true");
      assertRejected(command("entity_split").entityId(SATELLA), "fromEpisode is required");
      assertRejected(command("entity_split_clear"), "entityId is required");
      assertRejected(
          command("entity_split").entityId("21:character:luffy").fromEpisode(14), "entityId");
    }

    @Test
    @DisplayName("모르는 유형은 거절한다")
    void rejectsUnknownType() {
      assertRejected(command("glossary_correct").entityId(EMILIA), "commandType");
      assertRejected(command(null).entityId(EMILIA), "commandType");
    }

    private void assertRejected(Draft draft, String detailFragment) {
      assertThatThrownBy(() -> CharacterDecisionValidator.validate(draft.build()))
          .isInstanceOfSatisfying(
              CharacterException.class,
              exception -> {
                assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.INVALID_REQUEST);
                assertThat(exception.getMessage()).contains(detailFragment);
              });
    }
  }

  private static CharacterDecision validate(Draft draft) {
    return CharacterDecisionValidator.validate(draft.build());
  }

  private static Draft command(String commandType) {
    return new Draft(commandType);
  }

  /** 본문 한 벌 — 유형마다 다른 칸 조합을 한 줄씩 세우려고 둔다. 사유 기본값은 「사유」다. */
  private static final class Draft {

    private final String commandType;
    private String entityId;
    private String into;
    private String castId;
    private Integer revealFrom;
    private Boolean hidden;
    private Integer fromEpisode;
    private String reason = "사유";
    private Set<String> unknown = Set.of();

    private Draft(String commandType) {
      this.commandType = commandType;
    }

    Draft entityId(String value) {
      entityId = value;
      return this;
    }

    Draft into(String value) {
      into = value;
      return this;
    }

    Draft castId(String value) {
      castId = value;
      return this;
    }

    Draft revealFrom(Integer value) {
      revealFrom = value;
      return this;
    }

    Draft hidden(Boolean value) {
      hidden = value;
      return this;
    }

    Draft fromEpisode(Integer value) {
      fromEpisode = value;
      return this;
    }

    Draft reason(String value) {
      reason = value;
      return this;
    }

    Draft unknown(Set<String> value) {
      unknown = value;
      return this;
    }

    EnqueueCharacterDecisionCommand build() {
      return new EnqueueCharacterDecisionCommand(
          ANIME,
          commandType,
          entityId,
          into,
          castId,
          revealFrom,
          hidden,
          fromEpisode,
          reason,
          unknown,
          "admin-example");
    }
  }
}
