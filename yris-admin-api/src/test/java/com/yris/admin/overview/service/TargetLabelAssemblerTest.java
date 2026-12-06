package com.yris.admin.overview.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.yris.admin.overview.service.TargetLabelAssembler.LabelSource;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

/**
 * 대상 라벨 조립 — 유형 무리별 형식과 <strong>절대 실패하지 않는다</strong>는 성질.
 *
 * <p>형식은 화면이 읽는 문면이라 문자 단위로 고정한다. 그보다 중요한 것은 폴백인데, 그쪽은 계약이 값을 늘리거나 대상이 사라진 뒤에야 실제로 나타나므로 통합 테스트에서
 * 만들기 어렵다 — 조립기가 순수 함수라 여기서 전부 세울 수 있다.
 */
class TargetLabelAssemblerTest {

  private final TargetLabelAssembler assembler = new TargetLabelAssembler(new ObjectMapper());

  @Nested
  @DisplayName("유형 무리별 형식")
  class KnownTypes {

    @Test
    @DisplayName("뷰 대상은 회차·언어·블록 표시명으로 선다")
    void labelsViewTarget() {
      assertThat(
              label(
                  "block_regen",
                  "{\"anime_id\": 21, \"boundary_n\": 12, \"lang\": \"ko\","
                      + " \"block_type\": \"character-graph\"}"))
          .isEqualTo("12화 · KO · 인물 관계도");
    }

    /** 계약이 블록을 늘려도 라벨이 서야 한다 — 모르는 값은 슬러그가 그대로 표시명 자리에 온다. */
    @Test
    @DisplayName("모르는 블록 종류는 슬러그가 그대로 선다")
    void keepsUnknownBlockSlug() {
      assertThat(
              label(
                  "retranslate",
                  "{\"anime_id\": 21, \"boundary_n\": 1, \"lang\": \"en\","
                      + " \"block_type\": \"future-block\"}"))
          .isEqualTo("1화 · EN · future-block");
    }

    /** 세 방식이 같은 유형이라 교정값의 키 모양이 아니면 «이 뷰만인가, 원천까지인가, 지우는가»를 가를 수 없다. */
    @Test
    @DisplayName("값 교정은 교정값 모양으로 방식을 라벨 끝에 붙인다")
    void labelsCorrectionMode() {
      String targetKey =
          "{\"anime_id\": 21, \"boundary_n\": 12, \"lang\": \"en\", \"block_type\": \"ability-table\"}";
      assertThat(
              assembler.assemble(
                  new LabelSource(
                      "delta_correct",
                      targetKey,
                      "{\"view_path\": \"abilities.0\", \"corrected_fields\": {\"name\": \"x\"}}",
                      null,
                      null,
                      null)))
          .isEqualTo("12화 · EN · 능력 정리 · 이 뷰만 고치기");
      assertThat(
              assembler.assemble(
                  new LabelSource(
                      "delta_correct",
                      targetKey,
                      "{\"fold_key\": \"k\", \"corrected_fields\": {\"name\": \"x\"}}",
                      null,
                      null,
                      null)))
          .isEqualTo("12화 · EN · 능력 정리 · k · 원천 사실 고치기");
      assertThat(
              assembler.assemble(
                  new LabelSource(
                      "delta_correct",
                      targetKey,
                      "{\"fold_key\": \"k\", \"remove\": true}",
                      null,
                      null,
                      null)))
          .isEqualTo("12화 · EN · 능력 정리 · k · 카드 삭제");
    }

    /** 삭제 단위가 셋이라 «카드 삭제» 하나로는 무엇이 사라지는지 알 수 없다 — 사실 목록의 대기 표시와 같은 판정으로 가른다. */
    @Test
    @DisplayName("원천 사실 삭제는 단위(항목·회차 사실·카드)를, 회차 있는 고치기는 원천 사실 고치기를 꼬리로 세운다")
    void labelsRemovalUnits() {
      String targetKey =
          "{\"anime_id\": 21, \"boundary_n\": 7, \"lang\": \"en\", \"block_type\": \"character-graph\"}";

      assertThat(
              deltaLabel(
                  targetKey,
                  "{\"fold_key\": \"21:character:eren\", \"remove\": true,"
                      + " \"episode_ordinal\": 7, \"fact_path\": \"characters.0.relations.1\","
                      + " \"item_digest\": \"%s\"}".formatted("a".repeat(64))))
          .isEqualTo("7화 · EN · 인물 관계도 · 21:character:eren · 항목 삭제");
      assertThat(
              deltaLabel(
                  targetKey,
                  "{\"fold_key\": \"21:character:eren\", \"remove\": true, \"episode_ordinal\": 7}"))
          .isEqualTo("7화 · EN · 인물 관계도 · 21:character:eren · 회차 사실 삭제");
      assertThat(deltaLabel(targetKey, "{\"fold_key\": \"21:character:eren\", \"remove\": true}"))
          .isEqualTo("7화 · EN · 인물 관계도 · 21:character:eren · 카드 삭제");
      assertThat(
              deltaLabel(
                  targetKey,
                  "{\"fold_key\": \"21:character:eren\", \"episode_ordinal\": 7,"
                      + " \"corrected_fields\": {\"description\": \"x\"}}"))
          .isEqualTo("7화 · EN · 인물 관계도 · 21:character:eren · 원천 사실 고치기");
      assertThat(deltaLabel(targetKey, "{\"fold_key\": 3, \"remove\": true}"))
          .as("접기 키를 읽지 못하면 이 뷰만 고치기로 접는다")
          .isEqualTo("7화 · EN · 인물 관계도 · 이 뷰만 고치기");
    }

    private String deltaLabel(String targetKey, String correction) {
      return assembler.assemble(
          new LabelSource("delta_correct", targetKey, correction, null, null, null));
    }

    @Test
    @DisplayName("매핑 대상은 소스와 그 안의 대상을 잇는다")
    void labelsMappingTarget() {
      assertThat(
              label(
                  "mapping_correct",
                  "{\"anime_id\": 21, \"source\": \"subs\", \"entry\": \"ONE PIECE\","
                      + " \"file\": \"ep1.srt\"}"))
          .isEqualTo("자막 매핑 · subs/ONE PIECE");
      assertThat(
              label(
                  "source_mapping_correct",
                  "{\"anime_id\": 21, \"source\": \"tmdb\", \"source_key\": \"s1e1\"}"))
          .isEqualTo("자막 매핑 · tmdb/s1e1");
    }

    @Test
    @DisplayName("자막 부재 확정은 회차를 말한다")
    void labelsAbsenceTarget() {
      assertThat(
              label(
                  "subtitle_absence_confirm",
                  "{\"anime_id\": 21, \"source\": \"subs\", \"episode_ordinal\": 9}"))
          .isEqualTo("자막 부재 · 9화");
    }

    @Test
    @DisplayName("보강 후보는 후보 식별자를 말한다")
    void labelsEnrichmentTarget() {
      assertThat(label("enrich_promote", "{\"candidate_id\": \"cand-41\"}"))
          .isEqualTo("보강 후보 · cand-41");
    }

    /** 작품·종류 머리는 한 작품 화면에서 늘 같은 값이라 끝 이름만 선다. */
    @Test
    @DisplayName("등장인물 엔티티 결정은 인물과 엔티티 식별자의 끝 이름을 말한다")
    void labelsCharacterEntityTarget() {
      for (String type :
          new String[] {
            "entity_merge",
            "entity_unmerge",
            "cast_designate",
            "cast_designate_clear",
            "entity_split",
            "entity_split_clear"
          }) {
        assertThat(label(type, "{\"entity_id\": \"18:character:emilia\"}"))
            .as(type)
            .isEqualTo("인물 · emilia");
      }
      assertThat(label("entity_merge", "{\"entity_id\": \"18:character:iso:3fa2\"}"))
          .isEqualTo("인물 · 3fa2");
      assertThat(label("entity_merge", "{\"entity_id\": \"18:character:satella~14\"}"))
          .as("나누기로 생긴 새 인물")
          .isEqualTo("인물 · satella~14");
    }

    @Test
    @DisplayName("초상 결정은 AniList 캐릭터 번호를 말한다")
    void labelsPortraitTarget() {
      assertThat(label("portrait_reveal", "{\"anime_id\": 18, \"cast_id\": \"88572\"}"))
          .isEqualTo("초상 · AniList 88572");
      assertThat(label("portrait_reveal_clear", "{\"anime_id\": 18, \"cast_id\": \"88572\"}"))
          .isEqualTo("초상 · AniList 88572");
    }
  }

  @Nested
  @DisplayName("이름 조인이 필요한 대상")
  class JoinedNames {

    @Test
    @DisplayName("표기 교정은 등재 표기를 쓴다")
    void usesGlossaryDisplay() {
      assertThat(
              assembler.assemble(
                  new LabelSource(
                      "glossary_correct",
                      "{\"entity_id\": \"21:character:ferdinand\", \"lang\": \"ko\"}",
                      null,
                      "페르디난트",
                      "Ferdinand",
                      null)))
          .isEqualTo("표기 교정 · 페르디난트");
    }

    /** 한국어 표기를 아직 확보하지 못한 등재도 있다 — 그때는 원 표면이 사람이 읽을 수 있는 다음 이름이다. */
    @Test
    @DisplayName("한국어 표기가 없으면 원 표면으로 접힌다")
    void fallsBackToSurface() {
      assertThat(
              assembler.assemble(
                  new LabelSource(
                      "glossary_correct",
                      "{\"entity_id\": \"21:term:marines\", \"lang\": \"ko\"}",
                      null,
                      null,
                      "Marines",
                      null)))
          .isEqualTo("표기 교정 · Marines");
    }

    /** 등재가 사라져도 목록은 살아야 한다 — 라벨은 목록의 장식이지 조건이 아니다. */
    @Test
    @DisplayName("등재를 못 찾으면 식별자 원형으로 접힌다")
    void fallsBackToIdentifier() {
      assertThat(
              assembler.assemble(
                  new LabelSource(
                      "glossary_correct",
                      "{\"entity_id\": \"21:term:gone\", \"lang\": \"ko\"}",
                      null,
                      null,
                      null,
                      null)))
          .isEqualTo("표기 교정 · 21:term:gone");
    }

    @Test
    @DisplayName("후보 링크는 링크 행에서 플랫폼을 얻는다")
    void usesJoinedPlatform() {
      assertThat(
              assembler.assemble(
                  new LabelSource(
                      "song_link_confirm",
                      "{\"link_id\": \"51ed378f-deda-50e8-81a9-d25eb13a2cd5\"}",
                      null,
                      null,
                      null,
                      "youtube")))
          .isEqualTo("곡 링크 · YouTube");
    }

    /** 수기 신규는 대상 키 자체에 플랫폼과 곡이 있어 곡 키를 병기한다. */
    @Test
    @DisplayName("수기 링크는 플랫폼과 곡 키를 함께 말한다")
    void labelsManualSongLink() {
      assertThat(
              label(
                  "song_link_confirm",
                  "{\"anime_id\": 21, \"song_key\": \"21:music-releases:memories\","
                      + " \"platform\": \"spotify\"}"))
          .isEqualTo("곡 링크 · Spotify · 21:music-releases:memories");
    }

    @Test
    @DisplayName("링크 행을 못 찾으면 식별자 원형으로 접힌다")
    void fallsBackToLinkIdentifier() {
      assertThat(label("song_link_reject", "{\"link_id\": \"link-1\"}")).isEqualTo("곡 링크 · link-1");
    }
  }

  @Nested
  @DisplayName("절대 실패하지 않는다")
  class NeverFails {

    /** 계약이 유형을 하나 늘렸다는 이유로 카드가 통째로 비면 어드민은 그 작품에서 아무것도 할 수 없다. */
    @Test
    @DisplayName("표에 없는 유형은 슬러그와 대상 키 요약으로 선다")
    void labelsUnknownType() {
      assertThat(label("future_command", "{\"widget_id\": \"w-1\", \"anime_id\": 21}"))
          .isEqualTo("future_command · anime_id=21, widget_id=w-1");
    }

    /** 아는 유형인데 키가 비어 있는 행도 라벨이 서야 한다 — 계약이 형태를 보장해도 그 보장에 라벨을 걸지 않는다. */
    @Test
    @DisplayName("아는 유형인데 키가 모자라면 폴백으로 넘어간다")
    void fallsBackWhenKeyIsIncomplete() {
      assertThat(label("block_regen", "{\"anime_id\": 21}")).isEqualTo("block_regen · anime_id=21");
      assertThat(label("portrait_reveal", "{\"anime_id\": 18}"))
          .isEqualTo("portrait_reveal · anime_id=18");
      assertThat(label("entity_unmerge", "{}")).isEqualTo("entity_unmerge");
    }

    @Test
    @DisplayName("대상 키를 읽지 못해도 유형은 남는다")
    void survivesUnreadableTargetKey() {
      assertThat(label("block_regen", "not json at all")).isEqualTo("block_regen");
      assertThat(label("block_regen", null)).isEqualTo("block_regen");
    }

    @Test
    @DisplayName("유형조차 없어도 빈 라벨을 내지 않는다")
    void survivesMissingType() {
      assertThat(assembler.assemble(new LabelSource(null, null, null, null, null, null)))
          .isEqualTo("명령");
    }
  }

  private String label(String commandType, String targetKey) {
    return assembler.assemble(new LabelSource(commandType, targetKey, null, null, null, null));
  }
}
