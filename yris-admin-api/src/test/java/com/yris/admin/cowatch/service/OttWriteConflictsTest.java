package com.yris.admin.cowatch.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.yris.admin.common.exception.ErrorCode;
import com.yris.admin.cowatch.exception.CowatchException;
import com.yris.admin.crossdb.cowatch.entity.Provider;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;

/**
 * 제약 위반 → 409 변환(SPEC-FDH-409-admin §3.4 표, A41) — 쓰는 OTT에 따라 슬러그가 갈린다. 이름 실재는 {@code
 * CrossDatabaseWiringIT}.
 */
class OttWriteConflictsTest {

  @Test
  @DisplayName("A41 — 링크 표 유일 둘은 쓰는 OTT의 *-episode-in-use")
  void linkKeys() {
    for (String name :
        new String[] {
          "cowatch_episode_link_video_id_key", "cowatch_episode_link_episode_provider_key"
        }) {
      assertThat(slug(OttWriteConflicts.of(violation(name), Provider.TVING, null)))
          .isEqualTo(ErrorCode.TVING_EPISODE_IN_USE);
      assertThat(slug(OttWriteConflicts.of(violation(name), Provider.NETFLIX, null)))
          .isEqualTo(ErrorCode.NETFLIX_EPISODE_IN_USE);
    }
  }

  @Test
  @DisplayName("A41 — OTT 작품 유일은 쓰는 OTT의 *-title-already-attached + 작품 칸, 옛 넷플릭스 이름은 지금과 같다")
  void titleKeys() {
    RuntimeException tving =
        OttWriteConflicts.of(
            violation("cowatch_ott_title_title_external_key"), Provider.TVING, "P001336142");
    assertThat(slug(tving)).isEqualTo(ErrorCode.TVING_TITLE_ALREADY_ATTACHED);
    assertThat(((CowatchException) tving).getProperties())
        .containsEntry("tvingTitleId", "P001336142");
    assertThat(
            slug(
                OttWriteConflicts.of(
                    violation("cowatch_ott_title_title_external_key"),
                    Provider.NETFLIX,
                    "81234500")))
        .isEqualTo(ErrorCode.NETFLIX_TITLE_ALREADY_ATTACHED);
    assertThat(
            slug(
                OttWriteConflicts.of(
                    violation("cowatch_netflix_title_title_netflix_key"),
                    Provider.NETFLIX,
                    "81234500")))
        .isEqualTo(ErrorCode.NETFLIX_TITLE_ALREADY_ATTACHED);
    assertThat(
            slug(
                OttWriteConflicts.of(
                    violation("cowatch_episode_netflix_video_id_key"), Provider.NETFLIX, null)))
        .isEqualTo(ErrorCode.NETFLIX_EPISODE_IN_USE);
  }

  @Test
  @DisplayName("모르는 위반·TVING 쓰기의 옛 넷플릭스 이름은 그대로 던진다(5xx)")
  void unknownStaysAsIs() {
    DataIntegrityViolationException state = violation("cowatch_episode_link_state_check");
    assertThat(OttWriteConflicts.of(state, Provider.TVING, null)).isSameAs(state);
    DataIntegrityViolationException legacy = violation("cowatch_episode_netflix_video_id_key");
    assertThat(OttWriteConflicts.of(legacy, Provider.TVING, null)).isSameAs(legacy);
  }

  @Test
  @DisplayName("쿠팡플레이 쓰기 — 링크 표 유일은 coupang-play-episode-in-use, 작품 유일은 already-attached + 작품 칸")
  void coupangPlayKeys() {
    for (String name :
        new String[] {
          "cowatch_episode_link_video_id_key", "cowatch_episode_link_episode_provider_key"
        }) {
      assertThat(slug(OttWriteConflicts.of(violation(name), Provider.COUPANG_PLAY, null)))
          .isEqualTo(ErrorCode.COUPANG_PLAY_EPISODE_IN_USE);
    }
    String titleId = "84b84af0-277f-4e7f-b936-11c5825c005d";
    RuntimeException attached =
        OttWriteConflicts.of(
            violation("cowatch_ott_title_title_external_key"), Provider.COUPANG_PLAY, titleId);
    assertThat(slug(attached)).isEqualTo(ErrorCode.COUPANG_PLAY_TITLE_ALREADY_ATTACHED);
    assertThat(((CowatchException) attached).getProperties())
        .containsEntry("coupangPlayTitleId", titleId);
    DataIntegrityViolationException legacy = violation("cowatch_episode_netflix_video_id_key");
    assertThat(OttWriteConflicts.of(legacy, Provider.COUPANG_PLAY, null)).isSameAs(legacy);
  }

  private static DataIntegrityViolationException violation(String constraint) {
    return new DataIntegrityViolationException(
        "write failed", new RuntimeException("violates constraint \"" + constraint + "\""));
  }

  private static ErrorCode slug(RuntimeException exception) {
    return ((CowatchException) exception).getErrorCode();
  }
}
