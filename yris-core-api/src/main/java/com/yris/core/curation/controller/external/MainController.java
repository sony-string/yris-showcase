package com.yris.core.curation.controller.external;

import com.yris.core.common.observability.UsageEvent;
import com.yris.core.common.observability.UsageEventType;
import com.yris.core.common.observability.UsageEvents;
import com.yris.core.curation.dto.api.external.request.LanguageRequest;
import com.yris.core.curation.dto.api.external.response.GuideSectionResponse;
import com.yris.core.curation.dto.api.external.response.MainBootstrapResponse;
import com.yris.core.curation.dto.api.external.response.RecentGuideResponse;
import com.yris.core.curation.dto.interdomain.query.MainBootstrapQuery;
import com.yris.core.curation.dto.interdomain.result.GuideSectionResult;
import com.yris.core.curation.dto.interdomain.result.MainBootstrapResult;
import com.yris.core.curation.dto.interdomain.result.RecentGuideResult;
import com.yris.core.curation.service.MainBootstrapService;
import jakarta.validation.Valid;
import org.springframework.http.HttpHeaders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

/**
 * 메인 화면 부트스트랩 경계.
 *
 * <p>경로가 복수 명사 규약({@code /episodes} 등)을 따르지 않는 이유: 이 엔드포인트는 리소스 컬렉션이 아니라 <strong>한 화면의
 * 부트스트랩</strong>이다 (URL 네이밍 규칙의 명시적 예외 — {@code yris-docs/context/backend/api.md}).
 *
 * <p><strong>optional 인증</strong>이다 — 토큰이 없어도 401을 내지 않고 이어보기만 빈 배열로 내린다. 인증 헤더가 붙었다는 이유만으로 거부해도 안
 * 된다: 이 화면의 하한은 비로그인 사용자가 큐레이션을 보는 것이다.
 */
@RestController
public class MainController {

  private final MainBootstrapService mainBootstrapService;

  public MainController(MainBootstrapService mainBootstrapService) {
    this.mainBootstrapService = mainBootstrapService;
  }

  /**
   * 게시 섹션 메타 + 이어보기를 한 응답으로 내린다.
   *
   * @param request 표시 언어. 누락·미지원 값은 이 지점에서 400 ProblemDetail로 끊긴다.
   * @param authorization 인증 헤더. 값이 아니라 <strong>존재 여부</strong>만 도메인으로 넘긴다.
   */
  @GetMapping("/v1/main")
  MainBootstrapResponse getMainBootstrap(
      @Valid LanguageRequest request,
      @RequestHeader(name = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
    // TODO: 토큰 검증(서명·만료)이 auth 슬라이스 소유라 아직 없다 — 지금은 헤더 존재만 본다 ·
    // 회수조건: auth 필터가 develop에 도착하면 인증 주체를 SecurityContext에서 읽는다.
    MainBootstrapQuery query = new MainBootstrapQuery(request.lang(), authorization != null);
    MainBootstrapResponse response = toResponse(mainBootstrapService.load(query));
    UsageEvents.record(UsageEvent.of(UsageEventType.HOME_VIEW));
    return response;
  }

  /**
   * 도메인 계약 → 웹 경계 DTO. 변환이 controller 몫인 이유: 방향을 반대로 두면(응답 record가 {@code Result}를 알면) {@code
   * dto.api}가 {@code dto.interdomain}에 의존해 레이어 방향이 뒤집힌다.
   */
  private static MainBootstrapResponse toResponse(MainBootstrapResult result) {
    return new MainBootstrapResponse(
        result.guideSections().stream().map(MainController::toResponse).toList(),
        result.recentlyViewedGuides().stream().map(MainController::toResponse).toList());
  }

  private static GuideSectionResponse toResponse(GuideSectionResult section) {
    return new GuideSectionResponse(
        section.slug(),
        section.title(),
        section.sectionSubtitle(),
        section.displayOrder(),
        section.itemCount());
  }

  private static RecentGuideResponse toResponse(RecentGuideResult guide) {
    return new RecentGuideResponse(guide.animeId(), guide.title(), guide.coverAssetUrl());
  }
}
