package com.yris.admin.anime.dto.api.external.response;

/**
 * 커버 업로드 응답.
 *
 * <p>필드 이름이 {@code ...Url}인 것은 값이 완성 URL임을 이름에서 알게 하려는 전역 규칙이다({@code backend/api.md}). 저장된 값은 키이고,
 * 이 URL은 설정된 base에 그 키를 붙여 만든다.
 */
public record CoverUploadResponse(Long animeId, String coverAssetUrl) {}
