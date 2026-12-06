package com.yris.admin.anime.dto.interdomain.result;

/**
 * 작품 관리 편집 화면의 표시 정보 — 운영 DB({@code yris_core})의 제목·커버와 파이프라인이 수집한 영어 제목.
 *
 * <p>갈림은 서버가 판정해 싣는다. 화면이 두 값을 비교하면 규칙이 두 벌이 되고, 「작품·회차 메타」 탭과 다른 배지가 뜬다.
 *
 * @param titleKo 운영 DB 한국어 제목. 비면 {@code null}
 * @param titleEn 운영 DB 영어 제목. 비면 {@code null}
 * @param collectedTitleEn 파이프라인 작품 메타 대표 행의 영어 제목. 잡 전 작품이면 {@code null}
 * @param titleEnDiverged 두 영어 제목이 둘 다 있고 서로 다를 때만 참
 * @param coverAssetUrl 커버 절대 주소. 커버가 없으면 {@code null}
 */
public record AnimePresentationResult(
    long animeId,
    String titleKo,
    String titleEn,
    String collectedTitleEn,
    boolean titleEnDiverged,
    String coverAssetUrl) {}
