package com.yris.core.guide.dto.api.external.response;

/**
 * 요청 경계 회차 (ARCH §5.1 {@code episode}).
 *
 * <p>필드명은 DB 컬럼({@code season_number}·{@code episode_number})의 camelCase 짝이다(2026-07-29 택일). {@code
 * title}은 nullable — 소스가 회차 제목을 주지 않은 작품이다(LD-14). {@code prev}·{@code next}는 축 경계에서 null이며 게시 여부와
 * 무관하다(D-22 노출 예외 · D-40 — 미게시 회차로도 이동 가능, 도착지가 "준비 중"을 낸다).
 */
public record GuideEpisodeResponse(
    int seasonNumber,
    int episodeNumber,
    String title,
    EpisodeLinkResponse prev,
    EpisodeLinkResponse next) {}
