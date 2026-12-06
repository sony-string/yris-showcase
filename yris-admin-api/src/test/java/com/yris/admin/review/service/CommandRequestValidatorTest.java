package com.yris.admin.review.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.yris.admin.common.exception.ErrorCode;
import com.yris.admin.review.dto.interdomain.command.EnqueueReviewCommand;
import com.yris.admin.review.exception.ReviewException;
import com.yris.admin.review.service.CommandRequestValidator.ValidatedCommand;
import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

/**
 * 적재 검증 표 — 유형·사유·지침·교정값이 <strong>어떤 코드로 접히는가</strong>와, 통과한 교정값이 계약 표기로 접히는가.
 *
 * <p>값 대조를 하지 않는다는 것도 여기서 고정한다. 카드 구조를 서버가 알기 시작하면 블록 계약이 바뀔 때마다 서버를 다시 짜야 한다.
 */
class CommandRequestValidatorTest {

  private static final String VIEW_KEY = "21:3:ko:character-graph";
  private static final String ACTOR = "admin-example";

  private final ObjectMapper objectMapper = new ObjectMapper();
  private final CommandRequestValidator validator = new CommandRequestValidator(objectMapper);

  @Nested
  @DisplayName("유형·대상")
  class TypeAndTarget {

    @Test
    @DisplayName("이 표면 밖 유형은 400 invalid-request다")
    void rejectsTypesOutsideSurface() {
      assertRejected(command("soft_hide", VIEW_KEY, "사유", null, null), ErrorCode.INVALID_REQUEST);
      assertRejected(command(null, VIEW_KEY, "사유", null, null), ErrorCode.INVALID_REQUEST);
    }

    @Test
    @DisplayName("대상 뷰 키 형식 위반은 400 invalid-query다")
    void rejectsMalformedViewKey() {
      assertRejected(command("block_regen", "21:ko", "사유", null, null), ErrorCode.INVALID_QUERY);
      assertRejected(command("block_regen", null, "사유", null, null), ErrorCode.INVALID_QUERY);
    }
  }

  @Nested
  @DisplayName("사유·지침")
  class ReasonAndInstruction {

    /** 공백만 넣어 필수를 우회하는 길을 남기지 않는다. */
    @Test
    @DisplayName("사유가 없거나 공백뿐이면 400 invalid-request다")
    void requiresReason() {
      assertRejected(command("block_regen", VIEW_KEY, null, null, null), ErrorCode.INVALID_REQUEST);
      assertRejected(
          command("block_regen", VIEW_KEY, "   ", null, null), ErrorCode.INVALID_REQUEST);
      assertRejected(
          command("block_regen", VIEW_KEY, "가".repeat(1_001), null, null),
          ErrorCode.INVALID_REQUEST);
    }

    @Test
    @DisplayName("지침은 재생성·재번역에 필수이고 트림해 싣는다 — 공백만 있으면 없는 것이다")
    void instructionRequiredForRegenerationTypes() {
      ValidatedCommand regen =
          validator.validate(command("block_regen", VIEW_KEY, "사유", "  전투 축으로 ", null));
      assertThat(regen.instruction()).isEqualTo("전투 축으로");

      assertRejected(
          command("retranslate", VIEW_KEY, "사유", "   ", null), ErrorCode.INVALID_REQUEST);
      assertRejected(command("block_regen", VIEW_KEY, "사유", null, null), ErrorCode.INVALID_REQUEST);

      assertRejected(
          command("delta_correct", VIEW_KEY, "사유", "지침", correction("a.b", Map.of("x", 1))),
          ErrorCode.INVALID_REQUEST);
      assertRejected(
          command("block_regen", VIEW_KEY, "사유", "가".repeat(4_001), null),
          ErrorCode.INVALID_REQUEST);
    }
  }

  @Nested
  @DisplayName("교정값")
  class Correction {

    @Test
    @DisplayName("값 교정에 교정값이 없거나 다른 유형에 교정값이 있으면 400이다")
    void correctionPresenceMatchesType() {
      assertRejected(
          command("delta_correct", VIEW_KEY, "사유", null, null), ErrorCode.INVALID_REQUEST);
      assertRejected(
          command("block_regen", VIEW_KEY, "사유", null, correction("a", Map.of("x", 1))),
          ErrorCode.INVALID_REQUEST);
    }

    /** 키 표기만 접고 값은 그대로 — 소화기가 계약 표기 밖 키를 명시 거부한다. */
    @Test
    @DisplayName("통과한 두 키는 계약 표기로 접어 싣고 값은 대조하지 않는다")
    void foldsKeysWithoutInspectingValues() {
      ValidatedCommand validated =
          validator.validate(
              command(
                  "delta_correct",
                  VIEW_KEY,
                  "사유",
                  null,
                  correction("characters.2", Map.of("name", "조로", "unknown", 42))));

      assertThat(objectMapper.readTree(validated.correctionJson()))
          .isEqualTo(
              objectMapper.readTree(
                  "{\"view_path\":\"characters.2\",\"corrected_fields\":{\"name\":\"조로\",\"unknown\":42}}"));
    }

    @Test
    @DisplayName("빈 문자열 경로는 본문 최상위라 통과한다")
    void acceptsEmptyViewPath() {
      ValidatedCommand validated =
          validator.validate(
              command("delta_correct", VIEW_KEY, "사유", null, correction("", Map.of("note", "x"))));
      assertThat(validated.correctionJson()).contains("\"view_path\":\"\"");
    }

    @Test
    @DisplayName("원어(en) 뷰의 재번역은 400이다 — 지울 번역이 없다")
    void rejectsRetranslateOnSourceLanguageView() {
      assertRejected(
          command("retranslate", "21:3:en:timeline", "사유", "서술체로", null),
          ErrorCode.INVALID_REQUEST);
      assertThat(validator.validate(command("block_regen", "21:3:en:timeline", "사유", "지침", null)))
          .isNotNull();
    }

    @Test
    @DisplayName("수집 블록(삽입곡 정리)의 값 교정은 400이다 — 곡 값의 정본은 곡 저장이다")
    void rejectsCorrectionOnCollectedBlock() {
      assertRejected(
          command(
              "delta_correct",
              "21:3:ko:music-releases",
              "사유",
              null,
              correction("music.0", Map.of("title", "x"))),
          ErrorCode.INVALID_REQUEST);
      // 재생성·재번역은 같은 블록에서 그대로 열려 있다.
      assertThat(
              validator.validate(
                  command("block_regen", "21:3:ko:music-releases", "사유", "곡 순서 정정", null)))
          .isNotNull();
    }

    @Test
    @DisplayName("화면이 보낸 근원 교정 축은 와이어·계약 어느 표기로 와도 400이다")
    void rejectsSourceAxisInEitherNotation() {
      for (String key :
          new String[] {
            "foldKey", "fold_key", "factPath", "fact_path", "episodeOrdinal", "episode_ordinal"
          }) {
        Map<String, Object> raw = correction("a", Map.of("x", 1));
        raw.put(key, "value");
        assertRejected(
            command("delta_correct", VIEW_KEY, "사유", null, raw), ErrorCode.INVALID_REQUEST, key);
      }
      Map<String, Object> remove = new HashMap<>();
      remove.put("fold_key", "k");
      remove.put("remove", true);
      assertRejected(
          command("delta_correct", VIEW_KEY, "사유", null, remove), ErrorCode.INVALID_REQUEST);
    }

    @Test
    @DisplayName("모르는 최상위 키·경로 형식 위반·빈 필드 매핑은 400이다")
    void rejectsShapeViolations() {
      Map<String, Object> unknown = correction("a", Map.of("x", 1));
      unknown.put("typo", 1);
      assertRejected(
          command("delta_correct", VIEW_KEY, "사유", null, unknown), ErrorCode.INVALID_REQUEST);

      Map<String, Object> numericPath = new HashMap<>();
      numericPath.put("viewPath", 3);
      numericPath.put("correctedFields", Map.of("x", 1));
      assertRejected(
          command("delta_correct", VIEW_KEY, "사유", null, numericPath), ErrorCode.INVALID_REQUEST);

      assertRejected(
          command("delta_correct", VIEW_KEY, "사유", null, correction("a", Map.of())),
          ErrorCode.INVALID_REQUEST);
      Map<String, Object> missingFields = new HashMap<>();
      missingFields.put("viewPath", "a");
      assertRejected(
          command("delta_correct", VIEW_KEY, "사유", null, missingFields), ErrorCode.INVALID_REQUEST);
    }
  }

  @Nested
  @DisplayName("교정 방식")
  class Mode {

    private static final String SOURCE_VIEW_KEY = "21:3:en:ability-table";

    @Test
    @DisplayName("방식을 생략하거나 view로 주면 뷰 직접 교정이고 계약 표기로 접힌다")
    void viewModeIsDefault() {
      Map<String, Object> explicit = correction("abilities.0", Map.of("name", "x"));
      explicit.put("mode", "view");
      for (Map<String, Object> raw :
          java.util.List.of(correction("abilities.0", Map.of("name", "x")), explicit)) {
        ValidatedCommand validated =
            validator.validate(command("delta_correct", VIEW_KEY, "사유", null, raw));
        assertThat(validated.correction().mode()).isEqualTo(CorrectionMode.VIEW);
        assertThat(objectMapper.readTree(validated.correctionJson()))
            .isEqualTo(
                objectMapper.readTree(
                    "{\"view_path\":\"abilities.0\",\"corrected_fields\":{\"name\":\"x\"}}"));
      }
    }

    /** 근원 축은 서버가 카드 대응에서 채우므로 검증 표는 방식·경로·필드만 넘긴다. */
    @Test
    @DisplayName("원천 사실 고치기는 원어 뷰에서 통과하고 계약 접기는 카드 대응 뒤로 미룬다")
    void sourceModeOnSourceLanguage() {
      Map<String, Object> raw = correction("abilities.2", Map.of("name", "Spell Collection"));
      raw.put("mode", "source");

      ValidatedCommand validated =
          validator.validate(command("delta_correct", SOURCE_VIEW_KEY, "사유", null, raw));

      assertThat(validated.correction().mode()).isEqualTo(CorrectionMode.SOURCE);
      assertThat(validated.correction().viewPath()).isEqualTo("abilities.2");
      assertThat(validated.correction().correctedFields())
          .containsExactlyEntriesOf(Map.of("name", "Spell Collection"));
      assertThat(validated.correctionJson()).isNull();
    }

    @Test
    @DisplayName("카드 삭제는 경로만 받고 고칠 필드가 실리면 400이다")
    void removeModeTakesPathOnly() {
      Map<String, Object> raw = new HashMap<>();
      raw.put("mode", "remove");
      raw.put("viewPath", "abilities.2");
      ValidatedCommand validated =
          validator.validate(command("delta_correct", SOURCE_VIEW_KEY, "사유", null, raw));
      assertThat(validated.correction().mode()).isEqualTo(CorrectionMode.REMOVE);
      assertThat(validated.correction().correctedFields()).isNull();

      Map<String, Object> withFields = correction("abilities.2", Map.of("name", "x"));
      withFields.put("mode", "remove");
      assertRejected(
          command("delta_correct", SOURCE_VIEW_KEY, "사유", null, withFields),
          ErrorCode.INVALID_REQUEST);
    }

    /** 검수자는 한국어 화면에서 지적하고 영어 원문을 고쳐 넣는다 — 근원 두 방식은 번역 뷰에서도 열린다. */
    @Test
    @DisplayName("근원 두 방식은 번역 뷰에서도 통과한다")
    void sourceModesAcceptedOnTranslatedView() {
      Map<String, Object> source = correction("abilities.2", Map.of("name", "Spell Collection"));
      source.put("mode", "source");
      assertThat(
              validator
                  .validate(command("delta_correct", VIEW_KEY, "사유", null, source))
                  .correction()
                  .mode())
          .isEqualTo(CorrectionMode.SOURCE);

      Map<String, Object> remove = new HashMap<>();
      remove.put("mode", "remove");
      remove.put("viewPath", "abilities.2");
      assertThat(
              validator
                  .validate(command("delta_correct", VIEW_KEY, "사유", null, remove))
                  .correction()
                  .mode())
          .isEqualTo(CorrectionMode.REMOVE);
    }

    /** 사실은 영어로 저장된다 — 한국어 값이 원천에 섞이면 영어 뷰에 한국어가 나오고 재번역 입력도 오염된다. */
    @Test
    @DisplayName("원천 사실 고치기의 새 값에 한글이 있으면 목록 안쪽까지 400이고, 이 뷰만 고치기는 한글을 받는다")
    void sourceValuesMustBeEnglish() {
      Map<String, Object> korean = correction("abilities.2", Map.of("name", "마법 수집"));
      korean.put("mode", "source");
      assertRejected(
          command("delta_correct", SOURCE_VIEW_KEY, "사유", null, korean), ErrorCode.INVALID_REQUEST);

      Map<String, Object> nested =
          correction("battle.0", Map.of("aftermath", java.util.List.of("Fleet lost", "항로 봉쇄")));
      nested.put("mode", "source");
      assertRejected(
          command("delta_correct", SOURCE_VIEW_KEY, "사유", null, nested), ErrorCode.INVALID_REQUEST);

      assertThat(
              validator.validate(
                  command(
                      "delta_correct",
                      VIEW_KEY,
                      "사유",
                      null,
                      correction("abilities.2", Map.of("name", "마법 수집")))))
          .isNotNull();
    }

    /** 회차·사실 경로는 서버가 순번으로 카드 대응에서 다시 읽는다 — 화면은 순번만 보낸다. */
    @Test
    @DisplayName("회차 사실 순번은 원천 사실 고치기에서만 0 이상 정수로 받는다")
    void sourceIndexOnlyForSourceMode() {
      Map<String, Object> source = correction("abilities.2", Map.of("name", "Spell Collection"));
      source.put("mode", "source");
      source.put("sourceIndex", 1);
      assertThat(
              validator
                  .validate(command("delta_correct", SOURCE_VIEW_KEY, "사유", null, source))
                  .correction()
                  .sourceIndex())
          .isEqualTo(1);

      source.put("sourceIndex", -1);
      assertRejected(
          command("delta_correct", SOURCE_VIEW_KEY, "사유", null, source), ErrorCode.INVALID_REQUEST);
      source.put("sourceIndex", "1");
      assertRejected(
          command("delta_correct", SOURCE_VIEW_KEY, "사유", null, source), ErrorCode.INVALID_REQUEST);

      Map<String, Object> view = correction("abilities.2", Map.of("name", "x"));
      view.put("sourceIndex", 0);
      assertRejected(
          command("delta_correct", SOURCE_VIEW_KEY, "사유", null, view), ErrorCode.INVALID_REQUEST);
    }

    @Test
    @DisplayName("근원 방식이라도 화면이 근원 축을 실으면 400이고, 모르는 방식도 400이다")
    void rejectsSourceAxisAndUnknownMode() {
      Map<String, Object> withKey = correction("abilities.2", Map.of("name", "x"));
      withKey.put("mode", "source");
      withKey.put("foldKey", "spell");
      assertRejected(
          command("delta_correct", SOURCE_VIEW_KEY, "사유", null, withKey),
          ErrorCode.INVALID_REQUEST);

      Map<String, Object> unknown = correction("abilities.2", Map.of("name", "x"));
      unknown.put("mode", "delete");
      assertRejected(
          command("delta_correct", SOURCE_VIEW_KEY, "사유", null, unknown),
          ErrorCode.INVALID_REQUEST);
      unknown.put("mode", 1);
      assertRejected(
          command("delta_correct", SOURCE_VIEW_KEY, "사유", null, unknown),
          ErrorCode.INVALID_REQUEST);
    }
  }

  private static Map<String, Object> correction(String viewPath, Map<String, Object> fields) {
    Map<String, Object> raw = new HashMap<>();
    raw.put("viewPath", viewPath);
    raw.put("correctedFields", fields);
    return raw;
  }

  private static EnqueueReviewCommand command(
      String type, String viewKey, String reason, String instruction, Map<String, Object> raw) {
    return new EnqueueReviewCommand(type, viewKey, reason, instruction, raw, ACTOR);
  }

  private void assertRejected(EnqueueReviewCommand command, ErrorCode expected) {
    assertRejected(command, expected, "");
  }

  private void assertRejected(EnqueueReviewCommand command, ErrorCode expected, String label) {
    assertThatThrownBy(() -> validator.validate(command))
        .as(label)
        .isInstanceOfSatisfying(
            ReviewException.class,
            exception -> assertThat(exception.getErrorCode()).as(label).isEqualTo(expected));
  }
}
