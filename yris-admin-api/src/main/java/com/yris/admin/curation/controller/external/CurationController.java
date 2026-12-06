package com.yris.admin.curation.controller.external;

import com.yris.admin.common.security.AuthenticatedAdmin;
import com.yris.admin.curation.dto.api.external.request.CurationSectionRequest;
import com.yris.admin.curation.dto.api.external.request.PublishedSetRequest;
import com.yris.admin.curation.dto.api.external.response.CurationItemResponse;
import com.yris.admin.curation.dto.api.external.response.CurationSectionListResponse;
import com.yris.admin.curation.dto.api.external.response.CurationSectionResponse;
import com.yris.admin.curation.dto.api.external.response.CurationSectionResponse.LocalizedText;
import com.yris.admin.curation.dto.interdomain.command.ApplyPublishedSetCommand;
import com.yris.admin.curation.dto.interdomain.command.CreateSectionCommand;
import com.yris.admin.curation.dto.interdomain.command.CreateSectionCommand.ItemInput;
import com.yris.admin.curation.dto.interdomain.command.DeleteSectionCommand;
import com.yris.admin.curation.dto.interdomain.command.SaveSectionCommand;
import com.yris.admin.curation.dto.interdomain.query.CurationPageQuery;
import com.yris.admin.curation.dto.interdomain.result.CurationPageResult;
import com.yris.admin.curation.service.CurationService;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 큐레이션 저작·게시 표면 — 페이지 전체가 조회 하나를 모수로 쓴다.
 *
 * <p>게시 구성 반영({@code PUT /published-set})이 저장({@code PUT /&#123;sectionId&#125;})과 같은 동사·다른 자리인 것은
 * 계약 문면이다 — 리터럴 경로가 변수 경로보다 먼저 매칭되므로 충돌하지 않는다.
 */
@RestController
@RequestMapping("/v1/curations")
@RequiredArgsConstructor
public class CurationController {

  private final CurationService curationService;

  /**
   * 페이지 단일 모수 — 정렬(게시 순 → 보관 최근 저장순)·거르기는 서버가 끝낸다.
   *
   * @param status 게시 여부 거르기({@code published}·{@code archived}) — 생략이면 전량
   * @param query 제목(ko)·슬러그 부분일치 검색어 — 생략이면 거르지 않음
   */
  @GetMapping
  public CurationSectionListResponse page(
      @RequestParam(name = "status", required = false) String status,
      @RequestParam(name = "query", required = false) String query) {
    CurationPageResult result = curationService.page(new CurationPageQuery(status, query));
    return new CurationSectionListResponse(
        result.sections().stream().map(CurationController::toSection).toList());
  }

  /** 섹션 생성 — 보관 상태로 만들고 본문째 돌려준다(화면이 그 응답으로 편집기를 바로 연다). */
  @PostMapping
  public CurationSectionResponse create(
      @RequestBody CurationSectionRequest request, @AuthenticatedAdmin String actorName) {
    CurationPageResult.Section section =
        curationService.create(
            new CreateSectionCommand(
                request.slug(),
                textKo(request.title()),
                textEn(request.title()),
                textKo(request.subtitle()),
                textEn(request.subtitle()),
                toItemInputs(request.items()),
                actorName));
    return toSection(section);
  }

  /** 섹션 저장 — 요청이 곧 전체 상태다. 빈 바디 200이고 화면이 페이지 모수를 다시 읽는다. */
  @PutMapping("/{sectionId}")
  public void save(
      @PathVariable long sectionId,
      @RequestBody CurationSectionRequest request,
      @AuthenticatedAdmin String actorName) {
    curationService.save(
        new SaveSectionCommand(
            sectionId,
            request.slug(),
            textKo(request.title()),
            textEn(request.title()),
            textKo(request.subtitle()),
            textEn(request.subtitle()),
            toItemInputs(request.items()),
            actorName));
  }

  /** 섹션 삭제 — 보관 상태만. 게시 중이면 409로 «보관 후 가능»을 안내한다. */
  @DeleteMapping("/{sectionId}")
  public void delete(@PathVariable long sectionId, @AuthenticatedAdmin String actorName) {
    curationService.delete(new DeleteSectionCommand(sectionId, actorName));
  }

  /** 게시 구성 일괄 반영 — 배열 순서가 곧 게시 순서이고, 성공은 요청 전량 반영이다. */
  @PutMapping("/published-set")
  public void applyPublishedSet(
      @RequestBody PublishedSetRequest request, @AuthenticatedAdmin String actorName) {
    curationService.applyPublishedSet(
        new ApplyPublishedSetCommand(request.sectionIds(), actorName));
  }

  private static List<ItemInput> toItemInputs(List<CurationSectionRequest.Item> items) {
    if (items == null) {
      return List.of();
    }
    return items.stream()
        .map(
            item ->
                item == null
                    ? new ItemInput(null, null, null)
                    : new ItemInput(
                        item.animeId(),
                        textKo(item.recommendationReason()),
                        textEn(item.recommendationReason())))
        .toList();
  }

  private static String textKo(CurationSectionRequest.LocalizedText text) {
    return text == null ? null : text.ko();
  }

  private static String textEn(CurationSectionRequest.LocalizedText text) {
    return text == null ? null : text.en();
  }

  private static CurationSectionResponse toSection(CurationPageResult.Section section) {
    return new CurationSectionResponse(
        section.sectionId(),
        section.slug(),
        new LocalizedText(section.titleKo(), section.titleEn()),
        new LocalizedText(section.subtitleKo(), section.subtitleEn()),
        section.publishedOrder(),
        section.updatedAt(),
        section.items().stream().map(CurationController::toItem).toList());
  }

  private static CurationItemResponse toItem(CurationPageResult.Item item) {
    return new CurationItemResponse(
        item.animeId(),
        item.displayTitle(),
        item.coverUrl(),
        item.genreCode(),
        item.totalEpisodes(),
        item.opened(),
        item.displayOrder(),
        new LocalizedText(item.reasonKo(), item.reasonEn()));
  }
}
