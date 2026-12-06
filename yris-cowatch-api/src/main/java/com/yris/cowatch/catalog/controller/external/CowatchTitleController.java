package com.yris.cowatch.catalog.controller.external;

import com.yris.cowatch.catalog.dto.api.external.request.CowatchTitleListRequest;
import com.yris.cowatch.catalog.dto.api.external.response.CowatchTitleDetailResponse;
import com.yris.cowatch.catalog.dto.api.external.response.CowatchTitleListResponse;
import com.yris.cowatch.catalog.dto.interdomain.query.CowatchTitleSearchQuery;
import com.yris.cowatch.catalog.dto.interdomain.result.CowatchTitlePageResult;
import com.yris.cowatch.catalog.service.CowatchTitleQueryService;
import com.yris.cowatch.common.catalog.SupportedTitle;
import com.yris.cowatch.common.exception.InvalidRequestException;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

/**
 * 같이보기 작품 목록 {@code GET /v1/cowatch/titles}과 상세 {@code GET /v1/cowatch/titles/{cowatchTitleId}}.
 *
 * <p>인증이 선택이라 {@code Authorization} 헤더를 읽지 않는다 — 결과가 사용자와 무관해서, 만료·위조 토큰을 들고 와도 같은 본문이 나가야 한다. 성공
 * 응답에 캐시 헤더를 붙이지 않는다(공개 전환이 곧바로 나가야 한다).
 */
@RestController
public class CowatchTitleController {

  /** 검색어 상한 — 앞뒤 공백을 뺀 코드 포인트 수. 방 만들기 화면의 입력 상한과 같다. */
  static final int MAX_QUERY_CODE_POINTS = 100;

  private final CowatchTitleQueryService queryService;

  public CowatchTitleController(CowatchTitleQueryService queryService) {
    this.queryService = queryService;
  }

  /**
   * 공개 작품 목록·검색.
   *
   * @param request 쪽 번호와 검색어 — 쪽 번호 형식 오류는 공통 처리가 400 {@code invalid-request}로 바꾼다
   * @throws InvalidRequestException 검색어가 앞뒤 공백을 뺀 뒤 100자를 넘으면
   */
  @GetMapping("/v1/cowatch/titles")
  public CowatchTitleListResponse list(@Valid @ModelAttribute CowatchTitleListRequest request) {
    return toResponse(queryService.search(toQuery(request)));
  }

  /**
   * 공개 작품 하나 — 커버 키를 뺀 계약 모양.
   *
   * @param cowatchTitleId 같이보기 작품 ID. 정수가 아니면 공통 처리가 400 {@code invalid-request}로 바꾼다
   */
  @GetMapping("/v1/cowatch/titles/{cowatchTitleId}")
  public CowatchTitleDetailResponse detail(@PathVariable long cowatchTitleId) {
    SupportedTitle title = queryService.detail(cowatchTitleId);
    return new CowatchTitleDetailResponse(
        title.cowatchTitleId(), title.animeId(), title.title(), title.seasons());
  }

  private static CowatchTitleSearchQuery toQuery(CowatchTitleListRequest request) {
    String query = request.query() == null ? null : request.query().strip();
    if (query != null && query.codePointCount(0, query.length()) > MAX_QUERY_CODE_POINTS) {
      throw new InvalidRequestException();
    }
    return new CowatchTitleSearchQuery(
        query == null || query.isEmpty() ? null : query,
        request.page() == null ? 1 : request.page());
  }

  private static CowatchTitleListResponse toResponse(CowatchTitlePageResult result) {
    return new CowatchTitleListResponse(
        result.items().stream()
            .map(
                item ->
                    new CowatchTitleListResponse.Item(
                        item.cowatchTitleId(), item.animeId(), item.title(), item.coverAssetUrl()))
            .toList(),
        result.page(),
        result.size(),
        result.total());
  }
}
