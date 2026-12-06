package com.yris.admin.anime.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.yris.admin.anime.dto.interdomain.command.AnimeRegistrationCommand;
import com.yris.admin.anime.dto.interdomain.command.AnimeRegistrationCommand.AnilistMediaId;
import com.yris.admin.anime.dto.interdomain.command.AnimeRegistrationCommand.SourceToggles;
import com.yris.admin.anime.dto.interdomain.command.AnimeRegistrationCommand.SubtitleBasis;
import com.yris.admin.anime.exception.AnimeException;
import com.yris.admin.common.exception.ErrorCode;
import java.util.Arrays;
import java.util.List;
import java.util.function.UnaryOperator;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * 선검증 — 저장을 시작하기 <strong>전에</strong> 막는 규칙.
 *
 * <p>여기서 통과한 값은 core INSERT를 유발한다. 그래서 이 층이 놓치면 «깡통 행이 남는다»가 되고, 반대로 이 층이 과하면 계약이 받아 주는 정상 값이 서버에서
 * 막힌다 — 두 방향을 같은 무게로 본다(아래 {@code 계약 어휘를 복제하지 않는다} 절이 후자를 잡는다).
 */
class AnimeRegistrationValidatorTest {

  @Nested
  @DisplayName("위키 진입점")
  class WikiEntrypoint {

    @Test
    @DisplayName("비어 있으면 missing-required-field — 항목 이름을 detail에 담는다")
    void rejectsBlank() {
      assertSlug(
              () -> validate(command -> withWikiEntrypoint(command, "  ")),
              ErrorCode.MISSING_REQUIRED_FIELD)
          .hasMessage("wikiEntrypoint");
    }

    /** 스킴·경로·공백을 따로 검사하지 않는다 — 셋 다 슬래시나 공백류라 한 규칙에 걸린다. */
    @ParameterizedTest(name = "[{index}] {0}")
    @ValueSource(
        strings = {
          "https://onepiece.fandom.com",
          "onepiece.fandom.com/wiki/Luffy",
          "onepiece fandom.com"
        })
    @DisplayName("호스트 단독이 아니면 invalid-wiki-entrypoint")
    void rejectsNonBareHost(String wikiEntrypoint) {
      assertSlug(
          () -> validate(command -> withWikiEntrypoint(command, wikiEntrypoint)),
          ErrorCode.INVALID_WIKI_ENTRYPOINT);
    }

    @Test
    @DisplayName("앞뒤 공백은 잘라 내고 통과시킨다 — 붙여넣기의 흔한 결과다")
    void acceptsSurroundingWhitespace() {
      assertThatCode(
              () -> validate(command -> withWikiEntrypoint(command, " onepiece.fandom.com ")))
          .doesNotThrowAnyException();
    }
  }

  @Nested
  @DisplayName("AniList 미디어 식별자")
  class AnilistMediaIds {

    @Test
    @DisplayName("목록이 비면 missing-required-field — «안 채웠다»는 형태 위반과 다른 사유다")
    void rejectsEmptyList() {
      assertSlug(
              () -> validate(command -> withAnilistMediaIds(command, List.of())),
              ErrorCode.MISSING_REQUIRED_FIELD)
          .hasMessage("anilistMediaIds");
    }

    @Test
    @DisplayName("시즌 번호가 없으면 invalid-anilist-media-ids")
    void rejectsMissingSeason() {
      assertSlug(
          () ->
              validate(
                  command -> withAnilistMediaIds(command, List.of(new AnilistMediaId(null, 21)))),
          ErrorCode.INVALID_ANILIST_MEDIA_IDS);
    }

    @Test
    @DisplayName("같은 (시즌, 식별자) 쌍이 두 번 나오면 invalid-anilist-media-ids")
    void rejectsDuplicatePair() {
      assertSlug(
          () ->
              validate(
                  command ->
                      withAnilistMediaIds(
                          command, List.of(new AnilistMediaId(1, 21), new AnilistMediaId(1, 21)))),
          ErrorCode.INVALID_ANILIST_MEDIA_IDS);
    }

    @Test
    @DisplayName("같은 시즌에 다른 식별자 여럿은 통과시킨다 — 파트 분할 시즌은 AniList 항목이 파트마다 따로다(SD-14)")
    void acceptsMultipleMediaIdsPerSeason() {
      assertThatCode(
              () ->
                  validate(
                      command ->
                          withAnilistMediaIds(
                              command,
                              List.of(new AnilistMediaId(1, 21), new AnilistMediaId(1, 151_234)))))
          .doesNotThrowAnyException();
    }

    @Test
    @DisplayName("시즌이 다르면 여러 개를 통과시킨다 — 한 작품이 시즌마다 다른 미디어를 갖는다")
    void acceptsMultipleSeasons() {
      assertThatCode(
              () ->
                  validate(
                      command ->
                          withAnilistMediaIds(
                              command,
                              List.of(new AnilistMediaId(1, 21), new AnilistMediaId(2, 151_234)))))
          .doesNotThrowAnyException();
    }
  }

  @Nested
  @DisplayName("나머지 필수 항목")
  class RequiredFields {

    @Test
    @DisplayName("TMDB 식별자가 없으면 missing-required-field — 계약은 선택이지만 서버가 더 엄격하다")
    void rejectsMissingTmdbSeriesId() {
      assertSlug(
              () -> validate(command -> withTmdbSeriesId(command, null)),
              ErrorCode.MISSING_REQUIRED_FIELD)
          .hasMessage("tmdbSeriesId");
    }

    @Test
    @DisplayName("생성 블록이 0개면 missing-required-field — 공집합이면 잡이 뷰 0행으로 성공한다")
    void rejectsEmptyBlockSelection() {
      assertSlug(
              () -> validate(command -> withBlockSelection(command, List.of())),
              ErrorCode.MISSING_REQUIRED_FIELD)
          .hasMessage("blockSelection");
    }
  }

  @Test
  @DisplayName("삽입곡 원천이 none인데 삽입곡 블록을 고르면 music-source-block-conflict")
  void rejectsMusicSourceConflict() {
    assertSlug(
        () ->
            validate(
                command ->
                    withMusicSource(
                        withBlockSelection(command, List.of("episode-summary", "music-releases")),
                        "none")),
        ErrorCode.MUSIC_SOURCE_BLOCK_CONFLICT);
  }

  @Nested
  @DisplayName("자막 보충·회차 지정")
  class SubtitleBasisRules {

    /** SPEC-FDH-135-plot-basis-api 케이스 4 — 자막이 없으면 자막으로 줄거리를 만들 회차가 빈 채로 남는다. */
    @Test
    @DisplayName("자막 보충을 켜고 자막 수집을 끄면 subtitle-basis-requires-subs")
    void rejectsSubtitleModeWithoutSubs() {
      assertSlug(
          () ->
              validate(
                  command -> withSubtitle(command, true, null, new SourceToggles(false, true))),
          ErrorCode.SUBTITLE_BASIS_REQUIRES_SUBS);
    }

    /** 케이스 5 — 둘 다 끄는 것은 정상이다. 지정은 그대로 두고 저장한다(끄면 지정 보존). */
    @Test
    @DisplayName("자막 보충과 자막 수집을 함께 끄면 통과한다")
    void acceptsBothOff() {
      assertThatCode(
              () ->
                  validate(
                      command ->
                          withSubtitle(
                              command,
                              false,
                              new SubtitleBasis(List.of(101, 106), 121),
                              new SourceToggles(false, true))))
          .doesNotThrowAnyException();
    }

    /** 자막 수집 키가 없으면 계약은 수집 켜짐으로 읽는다 — 서버가 «꺼짐»으로 읽어 막으면 계약이 받는 값을 서버가 막는다. */
    @Test
    @DisplayName("자막 수집 값이 비어 있으면 켜짐으로 보고 통과시킨다")
    void treatsMissingSubsAsOn() {
      assertThatCode(
              () ->
                  validate(
                      command -> withSubtitle(command, true, null, new SourceToggles(null, true))))
          .doesNotThrowAnyException();
      assertThatCode(() -> validate(command -> withSubtitle(command, true, null, null)))
          .doesNotThrowAnyException();
    }

    /** 케이스 6 — 원소·시작점은 1 이상 통산 회차다. */
    @ParameterizedTest(name = "[{index}] {0}")
    @MethodSource("com.yris.admin.anime.service.AnimeRegistrationValidatorTest#malformedBases")
    @DisplayName("회차 지정 형태가 틀리면 invalid-subtitle-basis")
    void rejectsMalformedBasis(String label, SubtitleBasis basis) {
      assertSlug(
          () -> validate(command -> withSubtitle(command, true, basis, command.sourceToggles())),
          ErrorCode.INVALID_SUBTITLE_BASIS);
    }

    @Test
    @DisplayName("회차 목록이 비어 있으면 빈 지정으로 보고 통과시킨다")
    void acceptsNullOrdinalsAsEmpty() {
      assertThatCode(
              () ->
                  validate(
                      command ->
                          withSubtitle(
                              command, true, new SubtitleBasis(null, 1), command.sourceToggles())))
          .doesNotThrowAnyException();
    }
  }

  static Stream<Arguments> malformedBases() {
    return Stream.of(
        Arguments.of("ordinal 0", new SubtitleBasis(List.of(0), null)),
        Arguments.of("null ordinal", new SubtitleBasis(Arrays.asList(1, null), null)),
        Arguments.of("fromOrdinal 0", new SubtitleBasis(List.of(), 0)));
  }

  @Nested
  @DisplayName("계약 어휘를 복제하지 않는다")
  class NoVocabularyDuplication {

    /**
     * 계약이 허용하는 값을 서버가 <strong>하나도</strong> 거부하지 않아야 한다.
     *
     * <p>어휘를 서버에 복제하면 계약·BE·FE 세 벌이 되고, 계약에 값이 하나 늘 때 정상 입력이 서버에서 막힌다. 그 드리프트를 여기서 고정한다 — 어휘가 늘면 이
     * 목록만 고치면 되고, 서버 코드는 애초에 어휘를 모른다.
     */
    @Test
    @DisplayName("블록 어휘 10종 전량을 통과시킨다")
    void acceptsEveryBlockInContractVocabulary() {
      List<String> everyBlock =
          List.of(
              "episode-summary",
              "character-graph",
              "season-summary",
              "clue-board",
              "timeline",
              "music-releases",
              "world-memo",
              "battle-record",
              "deduction-board",
              "ability-table");

      assertThatCode(
              () ->
                  validate(
                      command ->
                          withMusicSource(withBlockSelection(command, everyBlock), "wiki_catalog")))
          .doesNotThrowAnyException();
    }

    @ParameterizedTest(name = "[{index}] {0}")
    @ValueSource(strings = {"none", "wiki_catalog", "manual", "episode_infobox"})
    @DisplayName("삽입곡 원천 4종 전량을 통과시킨다")
    void acceptsEveryMusicSourceInContractVocabulary(String musicSource) {
      assertThatCode(() -> validate(command -> withMusicSource(command, musicSource)))
          .doesNotThrowAnyException();
    }

    @Test
    @DisplayName("어휘 밖 블록도 여기서는 통과한다 — 판정은 계약 몫이다")
    void doesNotJudgeBlockVocabulary() {
      assertThatCode(() -> validate(command -> withBlockSelection(command, List.of("foo-block"))))
          .doesNotThrowAnyException();
    }
  }

  private static org.assertj.core.api.AbstractThrowableAssert<?, ? extends Throwable> assertSlug(
      Runnable action, ErrorCode expected) {
    return assertThatThrownBy(action::run)
        .isInstanceOfSatisfying(
            AnimeException.class,
            exception -> assertThat(exception.getErrorCode()).isEqualTo(expected));
  }

  private static void validate(UnaryOperator<AnimeRegistrationCommand> customizer) {
    AnimeRegistrationValidator.validate(customizer.apply(valid()));
  }

  /** 통과하는 최소 요청. 각 테스트는 여기서 <strong>한 항목만</strong> 바꿔 그 항목이 판정의 원인임을 분명히 한다. */
  private static AnimeRegistrationCommand valid() {
    return new AnimeRegistrationCommand(
        "onepiece.fandom.com",
        List.of(new AnilistMediaId(1, 21)),
        37_854L,
        List.of("episode-summary"),
        "wiki_catalog",
        new SourceToggles(true, false),
        null,
        null,
        "kyp");
  }

  private static AnimeRegistrationCommand withWikiEntrypoint(
      AnimeRegistrationCommand command, String wikiEntrypoint) {
    return new AnimeRegistrationCommand(
        wikiEntrypoint,
        command.anilistMediaIds(),
        command.tmdbSeriesId(),
        command.blockSelection(),
        command.musicSource(),
        command.sourceToggles(),
        command.useSubtitle(),
        command.subtitleBasis(),
        command.actorName());
  }

  private static AnimeRegistrationCommand withAnilistMediaIds(
      AnimeRegistrationCommand command, List<AnilistMediaId> anilistMediaIds) {
    return new AnimeRegistrationCommand(
        command.wikiEntrypoint(),
        anilistMediaIds,
        command.tmdbSeriesId(),
        command.blockSelection(),
        command.musicSource(),
        command.sourceToggles(),
        command.useSubtitle(),
        command.subtitleBasis(),
        command.actorName());
  }

  private static AnimeRegistrationCommand withTmdbSeriesId(
      AnimeRegistrationCommand command, Long tmdbSeriesId) {
    return new AnimeRegistrationCommand(
        command.wikiEntrypoint(),
        command.anilistMediaIds(),
        tmdbSeriesId,
        command.blockSelection(),
        command.musicSource(),
        command.sourceToggles(),
        command.useSubtitle(),
        command.subtitleBasis(),
        command.actorName());
  }

  private static AnimeRegistrationCommand withBlockSelection(
      AnimeRegistrationCommand command, List<String> blockSelection) {
    return new AnimeRegistrationCommand(
        command.wikiEntrypoint(),
        command.anilistMediaIds(),
        command.tmdbSeriesId(),
        blockSelection,
        command.musicSource(),
        command.sourceToggles(),
        command.useSubtitle(),
        command.subtitleBasis(),
        command.actorName());
  }

  private static AnimeRegistrationCommand withSubtitle(
      AnimeRegistrationCommand command,
      Boolean useSubtitle,
      SubtitleBasis subtitleBasis,
      SourceToggles sourceToggles) {
    return new AnimeRegistrationCommand(
        command.wikiEntrypoint(),
        command.anilistMediaIds(),
        command.tmdbSeriesId(),
        command.blockSelection(),
        command.musicSource(),
        sourceToggles,
        useSubtitle,
        subtitleBasis,
        command.actorName());
  }

  private static AnimeRegistrationCommand withMusicSource(
      AnimeRegistrationCommand command, String musicSource) {
    return new AnimeRegistrationCommand(
        command.wikiEntrypoint(),
        command.anilistMediaIds(),
        command.tmdbSeriesId(),
        command.blockSelection(),
        musicSource,
        command.sourceToggles(),
        command.useSubtitle(),
        command.subtitleBasis(),
        command.actorName());
  }
}
