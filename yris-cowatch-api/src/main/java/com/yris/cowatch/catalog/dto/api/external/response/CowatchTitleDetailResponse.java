package com.yris.cowatch.catalog.dto.api.external.response;

import com.yris.cowatch.common.catalog.AnimeTitle;
import com.yris.cowatch.common.catalog.Season;
import java.util.List;

/**
 * 작품 상세 — 서버 안 조회 결과({@link com.yris.cowatch.common.catalog.SupportedTitle})에서 포스터 키 둘(목록용·배너용)만 뺀
 * 것.
 *
 * <p>계약 레코드를 그대로 직렬화하지 않고 이 응답으로 옮긴다. 포스터 S3 키는 서버 안에서만 오가고 클라이언트 응답에 싣지 않는다 — 레코드를 그대로 내보내면 키가 샌다.
 * 작품명·시즌·회차는 계약 레코드를 재사용한다(칸 정의가 한 벌이어야 REST와 서버 안 조회가 어긋나지 않는다).
 *
 * @param cowatchTitleId 같이보기 작품 ID
 * @param animeId 이은 우리 작품 ID, 없으면 null
 * @param title TMDB 작품명
 * @param seasons TMDB 시즌 번호 순, 회차가 없으면 빈 목록
 */
public record CowatchTitleDetailResponse(
    long cowatchTitleId, Long animeId, AnimeTitle title, List<Season> seasons) {}
