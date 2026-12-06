package com.yris.cowatch.sync.controller.external;

import com.yris.cowatch.common.security.AuthenticatedUser;
import com.yris.cowatch.sync.dto.api.external.response.SyncStateResponse;
import com.yris.cowatch.sync.dto.interdomain.query.SyncStateQuery;
import com.yris.cowatch.sync.dto.interdomain.result.SyncStateResult;
import com.yris.cowatch.sync.service.SyncQueryService;
import java.util.UUID;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

/** 동기화 상태 조회 — 입장·재연결과 큰 버전의 스냅샷 때 확장이 부른다(계약 4-2의 동기화 조회). */
@RestController
public class SyncController {

  private final SyncQueryService queries;

  public SyncController(SyncQueryService queries) {
    this.queries = queries;
  }

  /**
   * 응답 순간 기준의 기준 상태 — {@code sync.state} 본문과 같은 모양, {@code cause}는 마지막 바뀜 원인.
   *
   * @param userId 요청자 — 그 방 참여자여야 한다
   * @param roomId 방
   */
  @GetMapping("/v1/rooms/{roomId}/sync")
  public SyncStateResponse get(@AuthenticatedUser UUID userId, @PathVariable String roomId) {
    return response(queries.get(new SyncStateQuery(roomId, userId)));
  }

  private static SyncStateResponse response(SyncStateResult result) {
    return new SyncStateResponse(
        result.episode(),
        result.status(),
        result.playing(),
        result.positionMs(),
        result.referenceAt(),
        result.syncVersion(),
        result.changeVersion(),
        result.reportSeq(),
        result.reportIntervalMs(),
        result.hostReporting(),
        result.hostGraceMs(),
        result.completed(),
        result.finalEpisode(),
        result.ott(),
        result.cause(),
        result.skip(),
        result.autoPlayInMs(),
        result.autoPlayArmed(),
        result.runtimeMs(),
        result.requestId());
  }
}
