package com.yris.admin.anime.dto.interdomain.result;

/**
 * 커버 업로드 반환.
 *
 * <p><strong>저장은 키, 반환은 완성 URL</strong>이다 — 저장된 행이 CDN 도메인 변경에 흔들리지 않게 하면서(ARCH §6 D-5 · {@code
 * FDH-9} SD-64), 화면은 바로 그릴 수 있는 값을 받는다.
 */
public record CoverUploadResult(Long animeId, String coverAssetUrl) {}
