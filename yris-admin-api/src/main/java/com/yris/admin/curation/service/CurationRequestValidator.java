package com.yris.admin.curation.service;

import com.yris.admin.curation.dto.interdomain.command.CreateSectionCommand.ItemInput;
import com.yris.admin.curation.exception.CurationException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 큐레이션 요청의 선검증·정규화 — 카탈로그 슬러그가 응답에 살려면 검증이 애노테이션이 아니라 여기 있어야 한다.
 *
 * <p>길이 상한은 저작 텍스트 확정값(영문이 한글의 두 배 — 표시 폭이 대략 두 배라서)이고, 개수 상한 20·20은 페이징 없는 조회를 계약으로 만드는 값이다. 글자 수는
 * UTF-16 단위다 — 화면의 글자 수 세기(JS {@code length})와 같은 잣대여야 한 쪽만 통과하는 값이 생기지 않는다.
 *
 * <p>공백 걷기는 {@code strip}(유니코드 공백 포함)이다 — 화면의 글자 걷기와 같은 잣대여야 전각 공백만 든 값이 서버만 통과하는 일이 없다. 선택 텍스트는
 * 공백을 걷어 비면 {@code null}로 접는다 — 공백만 든 값은 «저작됨»과 «미저작» 사이의 제3 상태를 만들고, 번역 테이블의 not-blank CHECK에도
 * 걸린다.
 */
final class CurationRequestValidator {

  static final int SLUG_MAX_LENGTH = 60;
  static final int TITLE_KO_MAX_LENGTH = 30;
  static final int TITLE_EN_MAX_LENGTH = 60;
  static final int SUBTITLE_KO_MAX_LENGTH = 60;
  static final int SUBTITLE_EN_MAX_LENGTH = 120;
  static final int REASON_KO_MAX_LENGTH = 50;
  static final int REASON_EN_MAX_LENGTH = 100;
  static final int MAX_SECTIONS = 20;
  static final int MAX_ITEMS_PER_SECTION = 20;
  static final int MAX_QUERY_LENGTH = 100;

  private static final Pattern SLUG_PATTERN = Pattern.compile("^[a-z0-9]+(-[a-z0-9]+)*$");
  private static final String STATUS_PUBLISHED = "published";
  private static final String STATUS_ARCHIVED = "archived";

  private CurationRequestValidator() {}

  /** 정규화가 끝난 섹션 저작 내용 — 선택 텍스트의 미저작은 전부 {@code null}이다. */
  record SectionContent(
      String slug,
      String titleKo,
      String titleEn,
      String subtitleKo,
      String subtitleEn,
      List<ItemContent> items) {}

  /** 정규화가 끝난 항목 하나. 순서는 목록 위치가 말한다. */
  record ItemContent(long animeId, String reasonKo, String reasonEn) {}

  static SectionContent sectionContent(
      String slug,
      String titleKo,
      String titleEn,
      String subtitleKo,
      String subtitleEn,
      List<ItemInput> items) {
    return new SectionContent(
        slug(slug),
        requiredText("title.ko", titleKo, TITLE_KO_MAX_LENGTH),
        optionalText("title.en", titleEn, TITLE_EN_MAX_LENGTH),
        optionalText("subtitle.ko", subtitleKo, SUBTITLE_KO_MAX_LENGTH),
        optionalText("subtitle.en", subtitleEn, SUBTITLE_EN_MAX_LENGTH),
        items(items));
  }

  static String slug(String raw) {
    String trimmed = raw == null ? "" : raw.strip();
    if (trimmed.isEmpty() || trimmed.length() > SLUG_MAX_LENGTH) {
      throw CurationException.invalidRequest(
          "slug must be 1 to %d characters after trimming, but was %d"
              .formatted(SLUG_MAX_LENGTH, trimmed.length()));
    }
    if (!SLUG_PATTERN.matcher(trimmed).matches()) {
      throw CurationException.invalidRequest(
          "slug must match lowercase-kebab (a-z, 0-9, single hyphens): " + trimmed);
    }
    return trimmed;
  }

  /** 게시 여부 거르기. 생략({@code null})은 거르지 않음이고, 값이 왔으면 두 어휘 밖은 거절한다. */
  static String status(String raw) {
    if (raw == null) {
      return null;
    }
    String trimmed = raw.strip();
    if (STATUS_PUBLISHED.equals(trimmed) || STATUS_ARCHIVED.equals(trimmed)) {
      return trimmed;
    }
    throw CurationException.invalidRequest(
        "status must be 'published' or 'archived', but was: " + raw);
  }

  /** 검색어 거르기. 생략은 거르지 않음, 값이 왔으면 공백을 걷어 1~100자다(작품 검색어 규칙과 동형). */
  static String searchText(String raw) {
    if (raw == null) {
      return null;
    }
    String trimmed = raw.strip();
    if (trimmed.isEmpty() || trimmed.length() > MAX_QUERY_LENGTH) {
      throw CurationException.invalidRequest(
          "query must be 1 to %d characters after trimming, but was %d"
              .formatted(MAX_QUERY_LENGTH, trimmed.length()));
    }
    return trimmed.toLowerCase(Locale.ROOT);
  }

  /** 반영 목록 — 전 원소 실존 검증은 쓰기 경계가 하고, 여기는 형태(원소·중복·상한)까지다. 빈 배열은 전량 비우기라 통과한다. */
  static List<Long> publishedSet(List<Long> raw) {
    if (raw == null) {
      throw CurationException.invalidRequest("sectionIds is required (empty array clears all)");
    }
    if (raw.size() > MAX_SECTIONS) {
      throw CurationException.invalidRequest(
          "sectionIds must hold at most %d entries, but was %d"
              .formatted(MAX_SECTIONS, raw.size()));
    }
    Set<Long> seen = new HashSet<>();
    for (Long sectionId : raw) {
      if (sectionId == null || sectionId <= 0) {
        throw CurationException.invalidRequest("sectionIds must be positive identifiers");
      }
      if (!seen.add(sectionId)) {
        throw CurationException.invalidRequest("sectionIds holds a duplicate: " + sectionId);
      }
    }
    return List.copyOf(raw);
  }

  private static List<ItemContent> items(List<ItemInput> raw) {
    List<ItemInput> inputs = raw == null ? List.of() : raw;
    if (inputs.size() > MAX_ITEMS_PER_SECTION) {
      throw CurationException.invalidRequest(
          "items must hold at most %d entries, but was %d"
              .formatted(MAX_ITEMS_PER_SECTION, inputs.size()));
    }
    Set<Long> seenAnimeIds = new HashSet<>();
    List<ItemContent> normalized = new ArrayList<>(inputs.size());
    for (ItemInput input : inputs) {
      if (input == null || input.animeId() == null || input.animeId() <= 0) {
        throw CurationException.invalidRequest("items[].animeId must be a positive identifier");
      }
      if (!seenAnimeIds.add(input.animeId())) {
        throw CurationException.invalidRequest(
            "items holds the same anime twice: " + input.animeId());
      }
      normalized.add(
          new ItemContent(
              input.animeId(),
              optionalText(
                  "items[].recommendationReason.ko", input.reasonKo(), REASON_KO_MAX_LENGTH),
              optionalText(
                  "items[].recommendationReason.en", input.reasonEn(), REASON_EN_MAX_LENGTH)));
    }
    return List.copyOf(normalized);
  }

  private static String requiredText(String field, String raw, int maxLength) {
    String trimmed = raw == null ? "" : raw.strip();
    if (trimmed.isEmpty() || trimmed.length() > maxLength) {
      throw CurationException.invalidRequest(
          "%s must be 1 to %d characters after trimming, but was %d"
              .formatted(field, maxLength, trimmed.length()));
    }
    return trimmed;
  }

  private static String optionalText(String field, String raw, int maxLength) {
    if (raw == null) {
      return null;
    }
    String trimmed = raw.strip();
    if (trimmed.isEmpty()) {
      return null;
    }
    if (trimmed.length() > maxLength) {
      throw CurationException.invalidRequest(
          "%s must be at most %d characters after trimming, but was %d"
              .formatted(field, maxLength, trimmed.length()));
    }
    return trimmed;
  }
}
