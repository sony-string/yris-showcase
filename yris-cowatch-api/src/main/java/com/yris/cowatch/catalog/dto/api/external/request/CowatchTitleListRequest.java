package com.yris.cowatch.catalog.dto.api.external.request;

import jakarta.validation.constraints.Positive;

/**
 * 작품 목록·검색 쿼리 파라미터. 칸이 없는 파라미터({@code size} 등)는 바인딩되지 않아 무시된다 — 한 쪽 크기는 서버가 정한다.
 *
 * <p>검색어 길이는 여기서 검사하지 않는다. 앞뒤 공백을 뺀 뒤 코드 포인트로 세야 해서 {@code @Size}(UTF-16 단위, 공백 포함)로는 맞출 수 없고,
 * 컨트롤러가 조회로 바꾸기 전에 판정한다.
 *
 * @param page 1부터 세는 쪽 번호. 없거나 빈 값({@code page=})이면 1
 * @param query 검색어 — 없거나 공백뿐이면 검색하지 않는다
 */
public record CowatchTitleListRequest(@Positive Integer page, String query) {}
