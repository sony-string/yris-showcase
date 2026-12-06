package com.yris.admin.publish.service;

import com.yris.admin.crossdb.core.entity.AnimeListBadge;
import com.yris.admin.crossdb.core.entity.AnimePublishStatus;
import com.yris.admin.crossdb.core.entity.BlockType;
import com.yris.admin.publish.exception.PublishException;
import java.util.Arrays;
import java.util.List;
import tools.jackson.databind.JsonNode;

/**
 * 게시 탭이 받는 값의 <strong>어휘·형식 판정</strong> — 위반은 전부 {@code invalid-request}다.
 *
 * <p><strong>애노테이션 검증에 맡기지 않는다.</strong> {@code @Valid}나 enum 바인딩에 기대면 Spring이 만든 4xx가 되고, 전역
 * 어드바이스가 그 {@code type}을 일괄로 덮어 오류 카탈로그의 슬러그가 응답에 나오지 않는다(ARCH-FDH-146 §5.1 경고 · SPEC §3.1 3항). 화면이
 * 그 슬러그로 문구를 고르므로 판정은 service가 져야 한다.
 *
 * <p>경계 회차만 여기서 판정하지 않는다 — 어긋남의 종류에 따라 답이 갈리기 때문이다. 정수가 아니면 여기서 400이지만, 정수인데 적재 범위 밖인 것은 «그 회차가
 * 없다»라 404이고 그 판정에는 적재 상한이 필요하다(SPEC §4 케이스 15·16).
 */
final class PublishRequestValidator {

  /** 기본 표시 언어 — 생략하면 이 값이다. */
  private static final String DEFAULT_LANG = "ko";

  /** 뷰 언어 어휘. 계약이 정한 둘뿐이다({@code materialized_view.lang} CHECK). */
  private static final List<String> LANGS = List.of("en", "ko");

  /** 목록 강조 어휘 — 거절 문구에 싣는 계약값. */
  private static final List<String> LIST_BADGES =
      Arrays.stream(AnimeListBadge.values()).map(AnimeListBadge::code).toList();

  private PublishRequestValidator() {}

  /**
   * 표시 언어 — 생략하면 {@code ko}다.
   *
   * <p>대소문자를 접지 않는다. 계약이 소문자 둘만 받으므로 {@code KO}는 어휘 밖 값이고, 접어 주면 «서버가 관대한 범위»가 계약과 갈린다.
   */
  static String lang(String raw) {
    if (raw == null || raw.isBlank()) {
      return DEFAULT_LANG;
    }
    if (!LANGS.contains(raw)) {
      throw PublishException.invalidRequest(
          "lang must be one of %s but was %s".formatted(LANGS, raw));
    }
    return raw;
  }

  /**
   * 블록 종류 — 비교 전용이고 <strong>필수</strong>다.
   *
   * <p>생략을 허용하지 않는 이유는 응답 크기다. 한 경계의 블록 열 종 × 본문 둘이 한 응답에 들어오면 수 MB가 된다.
   */
  static String blockType(String raw) {
    if (raw == null || raw.isBlank()) {
      throw PublishException.invalidRequest("blockType is required");
    }
    return BlockType.tryFrom(raw)
        .map(BlockType::code)
        .orElseThrow(
            () ->
                PublishException.invalidRequest(
                    "blockType %s is not a known block".formatted(raw)));
  }

  /**
   * 노출 상태 — 토글 두 종의 공통 바디 값이다.
   *
   * <p>{@code enum} 바인딩에 맡기지 않는 것이 여기서 특히 중요하다. 값 도메인이 소문자 둘인데 대문자를 관대하게 받으면 서빙 축에 다른 대소문자가 섞여
   * 들어가고, 작품 축에는 DB {@code CHECK}가 없어(V10) 이 판정이 유일한 가드다.
   */
  static AnimePublishStatus status(String raw) {
    if (raw == null || raw.isBlank()) {
      throw PublishException.invalidRequest("status is required");
    }
    for (AnimePublishStatus candidate : AnimePublishStatus.values()) {
      if (candidate.name().equals(raw)) {
        return candidate;
      }
    }
    throw PublishException.invalidRequest(
        "status must be one of %s but was %s".formatted(List.of(AnimePublishStatus.values()), raw));
  }

  /**
   * 목록 강조 — 바디 원문 노드를 판정한다. <strong>키는 필수</strong>이고 JSON {@code null}은 강조 끄기다.
   *
   * <p>키 누락을 끄기로 받지 않는다. 화면이 칸 이름을 틀리게 보내면 그 실수가 «강조 꺼짐»으로 조용히 저장되기 때문이다. 빈 문자열도 끄기로 받지 않고 어휘 밖 값으로
   * 거절한다 — 끄기의 표현은 {@code null} 하나다. 대소문자를 접지 않는 것은 {@link #status(String)}와 같은 이유다.
   *
   * @param node 바디의 {@code listBadge} 원문. 키가 없으면 {@code null}
   * @return 강조. JSON {@code null}이면 {@code null}(끄기)
   */
  static AnimeListBadge listBadge(JsonNode node) {
    if (node == null) {
      throw PublishException.invalidRequest(
          "listBadge is required (one of %s or null)".formatted(LIST_BADGES));
    }
    if (node.isNull()) {
      return null;
    }
    if (!node.isString()) {
      throw PublishException.invalidRequest(
          "listBadge must be one of %s or null".formatted(LIST_BADGES));
    }
    String raw = node.stringValue();
    return AnimeListBadge.tryFrom(raw)
        .orElseThrow(
            () ->
                PublishException.invalidRequest(
                    "listBadge must be one of %s or null but was %s".formatted(LIST_BADGES, raw)));
  }

  /**
   * 경계 회차의 <strong>형식</strong>만 본다 — 범위 판정은 적재 상한을 아는 쪽이 한다.
   *
   * @return 생략됐으면 {@code null} — 부르는 쪽이 적재 상한으로 채운다
   */
  static Integer boundary(String raw) {
    if (raw == null || raw.isBlank()) {
      return null;
    }
    try {
      return Integer.valueOf(raw.trim());
    } catch (NumberFormatException notANumber) {
      throw PublishException.invalidRequest(
          "boundary must be an integer but was %s".formatted(raw));
    }
  }
}
