package com.yris.admin.reveal.controller.external;

import com.yris.admin.common.dto.PageResponse;
import com.yris.admin.common.security.AuthenticatedAdmin;
import com.yris.admin.reveal.dto.api.external.request.NameRevealPreviewRequest;
import com.yris.admin.reveal.dto.api.external.request.NameRevealRevertRequest;
import com.yris.admin.reveal.dto.api.external.request.NameRevealSaveRequest;
import com.yris.admin.reveal.dto.api.external.response.NameRevealGroupResponse;
import com.yris.admin.reveal.dto.api.external.response.NameRevealPageResponse;
import com.yris.admin.reveal.dto.api.external.response.NameRevealResultResponse;
import com.yris.admin.reveal.dto.interdomain.command.PreviewNameRevealCommand;
import com.yris.admin.reveal.dto.interdomain.command.RevertNameRevealCommand;
import com.yris.admin.reveal.dto.interdomain.command.SaveNameRevealCommand;
import com.yris.admin.reveal.dto.interdomain.query.NameRevealGroupQuery;
import com.yris.admin.reveal.dto.interdomain.query.NameRevealListQuery;
import com.yris.admin.reveal.dto.interdomain.result.NameRevealGroupResult;
import com.yris.admin.reveal.dto.interdomain.result.NameRevealPageResult;
import com.yris.admin.reveal.dto.interdomain.result.NameRevealResult;
import com.yris.admin.reveal.service.NameRevealCommandService;
import com.yris.admin.reveal.service.NameRevealReader;
import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 공개 회차 탭의 HTTP 경계 — 목록·묶음 하나·미리보기·저장·자동값 되돌리기.
 *
 * <p>질의 파라미터를 문자열로, {@code required = false}로 받는다 — 형식 위반이 오류 카탈로그의 슬러그를 잃지 않게 검사는 서비스가 한다. 경로의 작품
 * 식별자만 정수다.
 *
 * <p>묶음은 키가 아니라 <strong>참조</strong>(base64url)로 경로에 싣는다 — 묶음 키에 {@code /}·{@code %}·공백이 들 수 있다.
 * 행위자는 세션에서만 온다. 본문으로 받으면 누구든 남의 이름으로 공개 회차를 바꾼다.
 */
@RestController
@RequestMapping("/v1/anime/{animeId}/name-reveals")
public class NameRevealController {

  private final NameRevealReader nameRevealReader;
  private final NameRevealCommandService nameRevealCommandService;

  public NameRevealController(
      NameRevealReader nameRevealReader, NameRevealCommandService nameRevealCommandService) {
    this.nameRevealReader = nameRevealReader;
    this.nameRevealCommandService = nameRevealCommandService;
  }

  /** 목록 한 쪽 — 범위를 넘는 쪽도 200이다(빈 목록과 전체 수). 없는 작품은 빈 쪽이다. */
  @GetMapping
  public NameRevealPageResponse list(
      @PathVariable long animeId,
      @RequestParam(name = "kind", required = false) String kind,
      @RequestParam(name = "q", required = false) String q,
      @RequestParam(name = "page", required = false) String page) {
    NameRevealPageResult result =
        nameRevealReader.page(new NameRevealListQuery(animeId, kind, q, page));
    return new NameRevealPageResponse(
        new PageResponse<>(
            result.items().stream().map(NameRevealController::toSummary).toList(),
            result.page(),
            result.size(),
            result.totalCount()),
        new NameRevealPageResponse.KindCounts(result.personCount(), result.abilityBattleCount()));
  }

  /** 묶음 하나 — 요약과 줄 전부. */
  @GetMapping("/{groupRef}")
  public NameRevealGroupResponse group(@PathVariable long animeId, @PathVariable String groupRef) {
    NameRevealGroupResult result =
        nameRevealReader.group(new NameRevealGroupQuery(animeId, groupRef));
    return new NameRevealGroupResponse(
        result.groupRef(),
        result.groupKey(),
        result.kind(),
        result.nameKo(),
        result.nameEn(),
        result.firstAppearance(),
        result.lastBoundary(),
        result.rows().stream().map(NameRevealController::toRow).toList());
  }

  /** 미리보기 — 아무것도 쓰지 않는다. */
  @PostMapping("/{groupRef}/preview")
  public NameRevealResultResponse preview(
      @PathVariable long animeId,
      @PathVariable String groupRef,
      @RequestBody NameRevealPreviewRequest request) {
    return toResponse(
        nameRevealCommandService.preview(
            new PreviewNameRevealCommand(animeId, groupRef, saveRows(request.rows()))));
  }

  /** 저장 — 세션 행위자로 계약 함수를 한 번 부른다. */
  @PutMapping("/{groupRef}")
  public NameRevealResultResponse save(
      @PathVariable long animeId,
      @PathVariable String groupRef,
      @RequestBody NameRevealSaveRequest request,
      @AuthenticatedAdmin String actorName) {
    return toResponse(
        nameRevealCommandService.save(
            new SaveNameRevealCommand(
                animeId, groupRef, saveRows(request.rows()), request.reason(), actorName)));
  }

  /** 자동값 되돌리기 — 고른 고정 줄의 근거만 비운다. */
  @PostMapping("/{groupRef}/revert")
  public NameRevealResultResponse revert(
      @PathVariable long animeId,
      @PathVariable String groupRef,
      @RequestBody NameRevealRevertRequest request,
      @AuthenticatedAdmin String actorName) {
    List<RevertNameRevealCommand.Row> rows =
        request.rows() == null
            ? null
            : request.rows().stream()
                .map(
                    row ->
                        row == null
                            ? null
                            : new RevertNameRevealCommand.Row(
                                row.nameKey(),
                                row.seenRevealStart(),
                                row.seenBasis(),
                                row.revert()))
                .toList();
    return toResponse(
        nameRevealCommandService.revert(
            new RevertNameRevealCommand(animeId, groupRef, rows, request.reason(), actorName)));
  }

  /** 본문 줄 → 명령 줄. 빈 원소·빈 목록도 그대로 넘긴다 — 판정은 서비스의 검사가 한다. */
  private static List<SaveNameRevealCommand.Row> saveRows(List<NameRevealSaveRequest.Row> rows) {
    if (rows == null) {
      return null;
    }
    return rows.stream()
        .map(
            row ->
                row == null
                    ? null
                    : new SaveNameRevealCommand.Row(
                        row.nameKey(),
                        row.seenRevealStart(),
                        row.seenBasis(),
                        row.change(),
                        row.revealStart()))
        .toList();
  }

  private static NameRevealPageResponse.GroupSummary toSummary(NameRevealPageResult.Group group) {
    return new NameRevealPageResponse.GroupSummary(
        group.groupRef(),
        group.groupKey(),
        group.kind(),
        group.nameKo(),
        group.nameEn(),
        group.surfaceCount(),
        group.maskedCount(),
        group.firstAppearance(),
        group.revealStart(),
        group.revealUniform(),
        group.laterThanFirst(),
        group.pinned(),
        group.lastHumanActor(),
        group.lastHumanAt(),
        group.recheck(),
        group.recheckNote() == null
            ? null
            : new NameRevealPageResponse.RecheckNote(
                group.recheckNote().surfaces(), group.recheckNote().releasedRevealStart()),
        group.maskPending());
  }

  private static NameRevealGroupResponse.Row toRow(NameRevealGroupResult.Row row) {
    return new NameRevealGroupResponse.Row(
        row.nameKey(),
        row.kind(),
        row.role(),
        row.source(),
        row.surfaces(),
        row.displayKo(),
        row.revealStart(),
        row.basis(),
        row.pinned(),
        row.lastHumanActor(),
        row.lastHumanAt(),
        row.recheck(),
        row.recheckSurfaces(),
        row.recheckReleasedRevealStart(),
        row.maskedCount(),
        row.maskPending());
  }

  private static NameRevealResultResponse toResponse(NameRevealResult result) {
    return new NameRevealResultResponse(
        result.rows().stream()
            .map(
                row ->
                    new NameRevealResultResponse.RowChange(
                        row.nameKey(),
                        row.before(),
                        row.after(),
                        row.direction(),
                        row.rangeFrom(),
                        row.rangeTo()))
            .toList(),
        new NameRevealResultResponse.Views(
            result.views().total(),
            result.views().approved(),
            result.views().published(),
            result.views().hidden(),
            result.views().other(),
            result.views().adminEdited(),
            result.views().mask(),
            result.views().unmask()),
        result.changeIds());
  }
}
