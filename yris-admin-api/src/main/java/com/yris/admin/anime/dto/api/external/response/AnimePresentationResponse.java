package com.yris.admin.anime.dto.api.external.response;

/**
 * 편집 화면 표시 정보 — {@code GET …/presentation}과 {@code PUT …/presentation/titles}가 같은 모양을 낸다.
 *
 * <p>값이 없으면 {@code null}로 나간다 — 빈 문자열로 바꾸면 «아직 없음»과 «빈 값을 저장함»이 구분되지 않는다.
 */
public record AnimePresentationResponse(
    long animeId,
    String titleKo,
    String titleEn,
    String collectedTitleEn,
    boolean titleEnDiverged,
    String coverAssetUrl) {}
