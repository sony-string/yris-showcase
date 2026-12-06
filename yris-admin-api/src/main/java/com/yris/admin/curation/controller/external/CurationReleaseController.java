package com.yris.admin.curation.controller.external;

import com.yris.admin.curation.dto.api.external.response.CurationReleaseListResponse;
import com.yris.admin.curation.dto.api.external.response.CurationReleaseListResponse.CompositionEntry;
import com.yris.admin.curation.dto.api.external.response.CurationReleaseListResponse.ReleaseEvent;
import com.yris.admin.curation.dto.interdomain.result.CurationReleasesResult;
import com.yris.admin.curation.service.CurationService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 게시 이력 표면 — 최근 20건·시간 역순.
 *
 * <p>모수 조회와 다른 컨트롤러인 것은 경로 자리 때문이고, 영역 격리와도 맞다 — 이력 조회가 실패해도 저작·반영 표면은 산다.
 */
@RestController
@RequestMapping("/v1/curation-releases")
@RequiredArgsConstructor
public class CurationReleaseController {

  private final CurationService curationService;

  @GetMapping
  public CurationReleaseListResponse releases() {
    CurationReleasesResult result = curationService.releases();
    return new CurationReleaseListResponse(
        result.events().stream().map(CurationReleaseController::toEvent).toList());
  }

  private static ReleaseEvent toEvent(CurationReleasesResult.Event event) {
    return new ReleaseEvent(
        event.eventId(),
        event.appliedAt(),
        event.actorName(),
        event.composition().stream()
            .map(
                entry ->
                    new CompositionEntry(entry.sectionId(), entry.titleKo(), entry.displayOrder()))
            .toList());
  }
}
