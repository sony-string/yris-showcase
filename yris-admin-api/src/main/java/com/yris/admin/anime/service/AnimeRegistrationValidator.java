package com.yris.admin.anime.service;

import com.yris.admin.anime.dto.interdomain.command.AnimeRegistrationCommand;
import com.yris.admin.anime.dto.interdomain.command.AnimeRegistrationCommand.AnilistMediaId;
import com.yris.admin.anime.dto.interdomain.command.AnimeRegistrationCommand.SourceToggles;
import com.yris.admin.anime.dto.interdomain.command.AnimeRegistrationCommand.SubtitleBasis;
import com.yris.admin.anime.exception.AnimeException;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * 저장 전 선검증 — 계약이 지고 있는 거부 규칙 14가지 중 <strong>ARCH §5가 400 코드를 정의한 것만</strong> 미리 잡는다.
 *
 * <p><strong>나머지를 일부러 안 잡는다.</strong> 블록 어휘 10종·소스 토글 키 2종·삽입곡 원천 어휘 3종을 서버가 복제하면 그 어휘가 계약·BE·FE
 * <strong>세 벌</strong>이 되고, 한 벌만 늘어나는 순간 정상 값이 서버에서 막힌다(ARCH §7 드리프트 리스크). 어휘의 정본은 계약 하나다.
 *
 * <p>받아들인 대가: 계약이 어휘로 거부하면 <strong>작품 식별자만 발급된 깡통 행</strong>이 남는다. 그 실패는 정상 경로에서 나오면 안 되는 값이라 드리프트
 * 경보로 다루고(SPEC §3.2), 회수는 응답의 확장 필드 {@code animeId}와 미완성 등록 조회가 맡는다.
 *
 * <p>검증 순서에 의미를 두지 않는다 — 첫 위반에서 던지므로 한 요청이 여러 사유를 한꺼번에 나르지 않는다. 폼이 이미 같은 규칙을 들고 있어 서버 응답으로 항목을 하나씩
 * 고쳐 나가는 흐름이 아니다.
 */
final class AnimeRegistrationValidator {

  /** 삽입곡 블록. 이 값 하나만 아는 것은 어휘 복제가 아니라 <strong>두 항목의 충돌 판정</strong>에 필요한 최소치다(ARCH §5 400 코드). */
  private static final String MUSIC_RELEASES_BLOCK = "music-releases";

  /** 삽입곡 원천 «없음». 위와 같은 이유로 이 값 하나만 안다. */
  private static final String MUSIC_SOURCE_NONE = "none";

  private AnimeRegistrationValidator() {}

  static void validate(AnimeRegistrationCommand command) {
    validateWikiEntrypoint(command.wikiEntrypoint());
    validateAnilistMediaIds(command.anilistMediaIds());
    requirePresent(command.tmdbSeriesId(), "tmdbSeriesId");
    validateBlockSelection(command.blockSelection());
    validateMusicSource(command.musicSource(), command.blockSelection());
    validateSubtitleMode(command.useSubtitle(), command.sourceToggles());
    validateSubtitleBasis(command.subtitleBasis());
  }

  /** 호스트 단독만 받는다. {@code https://}는 슬래시 때문에 자동으로 걸린다 — 스킴을 따로 검사할 필요가 없다. */
  private static void validateWikiEntrypoint(String wikiEntrypoint) {
    if (wikiEntrypoint == null || wikiEntrypoint.isBlank()) {
      throw AnimeException.missingRequiredField("wikiEntrypoint");
    }
    String trimmed = wikiEntrypoint.trim();
    if (trimmed
        .chars()
        .anyMatch(character -> character == '/' || Character.isWhitespace(character))) {
      throw AnimeException.invalidWikiEntrypoint(
          "wikiEntrypoint must be a bare host without scheme, path or whitespace");
    }
  }

  /**
   * 목록 자체의 부재와 원소의 형태 위반이 <strong>다른 슬러그</strong>다.
   *
   * <p>부재는 «항목을 안 채웠다»이고 형태 위반은 «채웠는데 값이 틀렸다»라, 화면이 붙일 문면이 다르다.
   */
  private static void validateAnilistMediaIds(List<AnilistMediaId> anilistMediaIds) {
    if (anilistMediaIds == null || anilistMediaIds.isEmpty()) {
      throw AnimeException.missingRequiredField("anilistMediaIds");
    }
    Set<AnilistMediaId> pairs = new HashSet<>();
    for (AnilistMediaId entry : anilistMediaIds) {
      if (entry == null || !isPositive(entry.season()) || !isPositive(entry.mediaId())) {
        throw AnimeException.invalidAnilistMediaIds(
            "each anilistMediaIds entry needs a positive season and mediaId");
      }
      // 한 시즌에 식별자 여럿은 정상이다(파트 분할 시즌 — SD-14). 계약이 거부하는 것은 같은 (시즌, 식별자) 쌍의 중복뿐이다.
      if (!pairs.add(entry)) {
        throw AnimeException.invalidAnilistMediaIds(
            "season %d / mediaId %d appears more than once"
                .formatted(entry.season(), entry.mediaId()));
      }
    }
  }

  /** 어휘·중복은 계약 몫이다. 여기서 보는 것은 «생성 모수가 공집합인가» 하나다. */
  private static void validateBlockSelection(List<String> blockSelection) {
    if (blockSelection == null || blockSelection.isEmpty()) {
      throw AnimeException.missingRequiredField("blockSelection");
    }
  }

  /**
   * 원천 어휘는 계약 몫이고, 여기서 보는 것은 <strong>두 항목의 충돌</strong>뿐이다.
   *
   * <p>원천 없이 삽입곡 블록을 고르면 잡은 완주하면서 그 블록만 빈 채로 남는다 — 실패가 아니라 «조용히 빈 결과»라서 저장 시점에 막는다.
   */
  private static void validateMusicSource(String musicSource, List<String> blockSelection) {
    if (musicSource == null || musicSource.isBlank()) {
      throw AnimeException.missingRequiredField("musicSource");
    }
    if (MUSIC_SOURCE_NONE.equals(musicSource)
        && blockSelection != null
        && blockSelection.contains(MUSIC_RELEASES_BLOCK)) {
      throw AnimeException.musicSourceBlockConflict(
          "musicSource is none while blockSelection contains " + MUSIC_RELEASES_BLOCK);
    }
  }

  /**
   * 자막 보충 × 자막 수집 — 삽입곡 원천 × 삽입곡 블록과 같은 모양의 <strong>두 항목 충돌</strong>이다.
   *
   * <p>자막 수집은 값이 {@code false}일 때만 꺼짐으로 본다. 값이 비어 있으면 계약이 «수집 켜짐»으로 읽으므로, 여기서 꺼짐으로 읽으면 계약이 받는 값을
   * 서버가 막게 된다. 자막 보충을 생략한 요청(저장값 유지)은 저장값을 모르는 이 층이 판정하지 않는다 — 그 조합은 계약이 저장값으로 다시 판정한다.
   */
  private static void validateSubtitleMode(Boolean useSubtitle, SourceToggles sourceToggles) {
    if (Boolean.TRUE.equals(useSubtitle)
        && sourceToggles != null
        && Boolean.FALSE.equals(sourceToggles.subs())) {
      throw AnimeException.subtitleBasisRequiresSubs(
          "useSubtitle is true while sourceToggles.subs is false");
    }
  }

  /** 회차 번호와 시작점은 1 이상 통산 회차다. 목록이 비어 있으면(없으면) 빈 지정이다. */
  private static void validateSubtitleBasis(SubtitleBasis subtitleBasis) {
    if (subtitleBasis == null) {
      return;
    }
    List<Integer> ordinals =
        subtitleBasis.ordinals() == null ? List.of() : subtitleBasis.ordinals();
    if (ordinals.stream().anyMatch(ordinal -> !isPositive(ordinal))) {
      throw AnimeException.invalidSubtitleBasis("every ordinal must be a positive episode ordinal");
    }
    if (subtitleBasis.fromOrdinal() != null && !isPositive(subtitleBasis.fromOrdinal())) {
      throw AnimeException.invalidSubtitleBasis("fromOrdinal must be a positive episode ordinal");
    }
  }

  private static void requirePresent(Object value, String field) {
    if (value == null) {
      throw AnimeException.missingRequiredField(field);
    }
  }

  private static boolean isPositive(Integer value) {
    return value != null && value > 0;
  }
}
