package com.yris.core.curation.controller.external;

import com.yris.core.curation.dto.api.external.request.LanguageRequest;
import com.yris.core.curation.dto.api.external.response.CurationItemResponse;
import com.yris.core.curation.dto.api.external.response.CurationSectionItemsResponse;
import com.yris.core.curation.dto.interdomain.query.CurationSectionItemsQuery;
import com.yris.core.curation.dto.interdomain.result.CurationItemResult;
import com.yris.core.curation.dto.interdomain.result.CurationSectionItemsResult;
import com.yris.core.curation.service.CurationSectionItemsService;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

/**
 * 섹션별 카드 조회 경계.
 *
 * <p>인증이 <strong>불요</strong>하다 — 응답에 사용자 스코프 데이터가 아예 없는 공개 화면이라, 인증을 붙이면 토큰 만료가 큐레이션 렌더 실패로 번진다.
 *
 * <p>조회 키가 경로 세그먼트 {@code slug}인 이유: 저작 텍스트를 키로 쓰면 언어별로 캐시가 갈리고 카피 수정이 URL을 파괴한다. slug는 언어 불변이다.
 */
@RestController
public class CurationSectionController {

  private final CurationSectionItemsService curationSectionItemsService;

  public CurationSectionController(CurationSectionItemsService curationSectionItemsService) {
    this.curationSectionItemsService = curationSectionItemsService;
  }

  /**
   * 한 섹션의 카드 목록.
   *
   * <p>정상 흐름에서는 부트스트랩이 준 slug만 부르므로 404에 도달하지 않는다 — 이 방어는 slug가 URL이라 손으로 칠 수 있기 때문에 둔다.
   *
   * @param slug 섹션의 안정 URL 식별자
   * @param request 표시 언어. 검증이 웹 경계라 잘못된 {@code lang}은 404보다 먼저 400으로 끊긴다.
   */
  @GetMapping("/v1/curation-sections/{slug}/items")
  CurationSectionItemsResponse getSectionItems(
      @PathVariable String slug, @Valid LanguageRequest request) {
    CurationSectionItemsQuery query = new CurationSectionItemsQuery(slug, request.lang());
    return toResponse(curationSectionItemsService.load(query));
  }

  /**
   * 도메인 계약 → 웹 경계 DTO. 변환이 controller 몫인 이유: 방향을 반대로 두면(응답 record가 {@code Result}를 알면) {@code
   * dto.api}가 {@code dto.interdomain}에 의존해 레이어 방향이 뒤집힌다.
   */
  private static CurationSectionItemsResponse toResponse(CurationSectionItemsResult result) {
    return new CurationSectionItemsResponse(
        result.items().stream().map(CurationSectionController::toResponse).toList());
  }

  private static CurationItemResponse toResponse(CurationItemResult item) {
    return new CurationItemResponse(
        item.animeId(),
        item.title(),
        item.coverAssetUrl(),
        item.genreCode(),
        item.totalEpisodes(),
        item.recommendationReason(),
        item.hasViewableGuide());
  }
}
