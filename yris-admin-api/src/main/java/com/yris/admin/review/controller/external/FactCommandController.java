package com.yris.admin.review.controller.external;

import com.yris.admin.common.security.AuthenticatedAdmin;
import com.yris.admin.review.dto.api.external.request.FactCorrectionRequest;
import com.yris.admin.review.dto.api.external.request.FactRemovalRequest;
import com.yris.admin.review.dto.api.external.response.FactCommandResponse;
import com.yris.admin.review.dto.interdomain.command.CorrectFactCommand;
import com.yris.admin.review.dto.interdomain.command.CorrectFactCommand.FactRef;
import com.yris.admin.review.dto.interdomain.command.RemoveFactCommand;
import com.yris.admin.review.dto.interdomain.result.FactCommandResult;
import com.yris.admin.review.service.FactCommandService;
import java.util.UUID;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 사실 목록 쓰기의 HTTP 경계 — 고치기·지우기.
 *
 * <p>적재자 이름은 세션에서만 온다. 바디로 받으면 누구든 남의 이름으로 명령을 남기고, 응답의 «내 명령» 판정도 그 이름을 믿게 된다.
 */
@RestController
@RequestMapping("/v1/anime")
public class FactCommandController {

  private final FactCommandService factCommandService;

  public FactCommandController(FactCommandService factCommandService) {
    this.factCommandService = factCommandService;
  }

  /** 고친다 — 바뀐 항목마다 명령 하나, 겹친 대기 명령은 교체. */
  @PostMapping("/{animeId}/facts/corrections")
  public FactCommandResponse correct(
      @PathVariable long animeId,
      @RequestBody FactCorrectionRequest request,
      @AuthenticatedAdmin String actorName) {
    FactCorrectionRequest.FactTarget fact = request.fact();
    return toResponse(
        factCommandService.correct(
            new CorrectFactCommand(
                animeId,
                fact == null
                    ? null
                    : new FactRef(fact.episode(), fact.block(), fact.foldKey(), fact.ordinal()),
                request.items() == null
                    ? null
                    : request.items().stream()
                        .map(
                            item ->
                                item == null
                                    ? null
                                    : new CorrectFactCommand.Item(
                                        item.path(), item.digest(), item.fields()))
                        .toList(),
                request.reason(),
                actorName)));
  }

  /** 지운다 — 단위에 맞는 삭제 명령 하나, 겹친 대기 명령은 교체. */
  @PostMapping("/{animeId}/facts/removals")
  public FactCommandResponse remove(
      @PathVariable long animeId,
      @RequestBody FactRemovalRequest request,
      @AuthenticatedAdmin String actorName) {
    FactRemovalRequest.FactTarget fact = request.fact();
    return toResponse(
        factCommandService.remove(
            new RemoveFactCommand(
                animeId,
                request.unit(),
                fact == null
                    ? null
                    : new FactRef(fact.episode(), fact.block(), fact.foldKey(), fact.ordinal()),
                request.itemPath(),
                request.itemDigest(),
                request.reason(),
                actorName)));
  }

  private static FactCommandResponse toResponse(FactCommandResult result) {
    return new FactCommandResponse(
        result.commandIds().stream().map(UUID::toString).toList(),
        result.replaced().stream()
            .map(
                replaced ->
                    new FactCommandResponse.Replaced(
                        replaced.commandId().toString(),
                        replaced.actorName(),
                        replaced.createdAt(),
                        replaced.mine(),
                        replaced.label()))
            .toList());
  }
}
