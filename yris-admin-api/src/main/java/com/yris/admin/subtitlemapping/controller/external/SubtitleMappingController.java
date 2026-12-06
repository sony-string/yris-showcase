package com.yris.admin.subtitlemapping.controller.external;

import com.yris.admin.common.security.AuthenticatedAdmin;
import com.yris.admin.subtitlemapping.dto.api.external.request.SubtitleMappingRequest;
import com.yris.admin.subtitlemapping.dto.api.external.response.SubtitleMappingListResponse;
import com.yris.admin.subtitlemapping.dto.interdomain.command.MapSubtitleFileCommand;
import com.yris.admin.subtitlemapping.dto.interdomain.result.SubtitleMappingStatusResult;
import com.yris.admin.subtitlemapping.service.SubtitleMappingService;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 「자막 매핑」 탭의 HTTP 경계 — 조회 1종과 쓰기 1종(ARCH §5).
 *
 * <p>쓰기가 {@code PUT}인 것은 계약이 회차 고정 키 upsert라 매핑과 재매핑이 같은 호출이기 때문이다(멱등 갈아 끼움 — ARCH §6 D-8). 같은 요청을
 * 다시 보내도 결과가 같다.
 *
 * <p>수행자 이름은 <strong>세션에서만</strong> 온다({@code @AuthenticatedAdmin}). 바디로 받으면 누구든 남의 이름으로 계약의 감사 열을
 * 채울 수 있다. 세션이 없으면 인증 인터셉터가 401로 막으므로 여기에는 그 분기가 없다.
 *
 * <p>검증을 컨트롤러가 하지 않는다 — 주소 값 판정은 계약 거부(409) 하나로 일원화한다(같은 규칙을 두 벌 유지하지 않는다). 성공 응답이 빈 바디인 것은 화면이 성공
 * 시 그 작품의 조회를 무효화해 다시 읽기 때문이다(즉시 쓰기 — 재조회가 곧 반영 확인).
 */
@RestController
@RequestMapping("/v1/anime/{animeId}")
public class SubtitleMappingController {

  private final SubtitleMappingService subtitleMappingService;

  public SubtitleMappingController(SubtitleMappingService subtitleMappingService) {
    this.subtitleMappingService = subtitleMappingService;
  }

  /** 회차 축 현황 전량 — 행마다 판정된 상태·대표 파일·부재 의심 보조 값. 쪽 나누기·필터 파라미터가 없다(ARCH §6 D-4). */
  @GetMapping("/subtitle-mappings")
  public SubtitleMappingListResponse subtitleMappings(@PathVariable long animeId) {
    SubtitleMappingStatusResult result = subtitleMappingService.mappingStatus(animeId);
    return new SubtitleMappingListResponse(
        result.source(),
        result.axisSize(),
        result.unmappedCount(),
        result.rows().stream().map(SubtitleMappingController::toRow).toList());
  }

  /** 주소 직접 매핑·재매핑 — <strong>즉시 쓰기</strong>다(명령 큐 비경유, 소화 대기 표시 없음). */
  @PutMapping(
      path = "/subtitle-mappings/{episodeOrdinal}",
      consumes = MediaType.APPLICATION_JSON_VALUE)
  public void mapSubtitleFile(
      @PathVariable long animeId,
      @PathVariable int episodeOrdinal,
      @RequestBody SubtitleMappingRequest request,
      @AuthenticatedAdmin String actorName) {
    subtitleMappingService.mapSubtitleFile(
        new MapSubtitleFileCommand(animeId, episodeOrdinal, request.fileUrl(), actorName));
  }

  private static SubtitleMappingListResponse.Row toRow(SubtitleMappingStatusResult.Row row) {
    return new SubtitleMappingListResponse.Row(
        row.episodeOrdinal(),
        row.status().name(),
        row.file(),
        row.fileUrl(),
        row.entry(),
        row.entryUrl(),
        row.fileCount(),
        row.absence() == null
            ? null
            : new SubtitleMappingListResponse.Absence(
                row.absence().candidateCount(),
                row.absence().marker(),
                row.absence().sourceEntry(),
                row.absence().sourceEntryUrl()));
  }
}
