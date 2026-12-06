package com.yris.admin.song.controller.external;

import com.yris.admin.common.security.AuthenticatedAdmin;
import com.yris.admin.song.dto.api.external.request.ManualSongLinkRequest;
import com.yris.admin.song.dto.api.external.request.SongSaveRequest;
import com.yris.admin.song.dto.api.external.response.SongListResponse;
import com.yris.admin.song.dto.interdomain.command.ApproveSongLinkCommand;
import com.yris.admin.song.dto.interdomain.command.CancelSlotJudgmentsCommand;
import com.yris.admin.song.dto.interdomain.command.RecordSongLinkVerificationCommand;
import com.yris.admin.song.dto.interdomain.command.RegisterManualSongLinkCommand;
import com.yris.admin.song.dto.interdomain.command.RegisterSongCommand;
import com.yris.admin.song.dto.interdomain.command.RejectSongLinkCommand;
import com.yris.admin.song.dto.interdomain.result.SongListResult;
import com.yris.admin.song.service.SongService;
import java.util.UUID;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 「삽입곡 링크」 탭의 HTTP 경계 — 곡 목록 조회 1종 + 쓰기 6종(ARCH-FDH-141 §5).
 *
 * <p>{@code songKey}는 <strong>경로 세그먼트</strong>가 나른다. 실값이 {@code 21:music-releases:memories} 꼴로 콜론을
 * 품는데 콜론은 경로 세그먼트 허용 문자이고, 화면이 인코딩한 값을 {@code @PathVariable}이 디코딩해 가공 없이 넘긴다. 인코딩된 슬래시는 서블릿 컨테이너가
 * 컨트롤러 전에 400으로 거절하므로 여기서 다시 보지 않는다(SPEC §3 경로 규약).
 *
 * <p>수행자 이름은 <strong>세션에서만</strong> 온다({@code @AuthenticatedAdmin}). 바디로 받으면 누구든 남의 이름으로 계약의 감사 열을
 * 채울 수 있다. 세션이 없으면 인증 인터셉터가 401로 막으므로 여기에는 그 분기가 없다.
 *
 * <p>검증을 컨트롤러가 하지 않는다 — 애노테이션 검증에 맡기면 프레임워크가 만든 4xx가 되어 오류 카탈로그의 {@code detail}이 응답에 나오지 않는다. 단
 * {@code linkId}의 UUID 형식만은 파라미터 타입이 지고, 그 실패는 전역 핸들러가 {@code invalid-request}로 덮는다.
 *
 * <p>쓰기 6종의 성공 응답이 빈 바디인 것은 화면이 성공 시 그 작품의 목록을 무효화해 다시 읽기 때문이다. 반영 시점(곡 즉시·링크 소화 후)과 반영 실행 자리(작품 개요
 * 탭)의 안내 문면은 화면이 그린다.
 */
@RestController
@RequestMapping("/v1/anime/{animeId}/songs")
public class SongController {

  private final SongService songService;

  public SongController(SongService songService) {
    this.songService = songService;
  }

  /** 곡 목록 — 곡·링크·명령 세 표면을 곡 단위 한 응답으로, 전량이다. 쿼리 파라미터가 없다. */
  @GetMapping
  public SongListResponse listSongs(@PathVariable long animeId) {
    SongListResult result = songService.listSongs(animeId);
    return new SongListResponse(result.items().stream().map(SongController::toRow).toList());
  }

  private static SongListResponse.SongRow toRow(SongListResult.SongRow row) {
    return new SongListResponse.SongRow(
        row.animeId(),
        row.title(),
        row.kind(),
        row.artist(),
        row.startOrdinal(),
        row.endOrdinal(),
        row.episodeRange(),
        row.provenance(),
        row.issue(),
        row.actorName(),
        row.songKey(),
        row.slots() == null
            ? null
            : new SongListResponse.Slots(
                toSlot(row.slots().youtube()), toSlot(row.slots().spotify())));
  }

  private static SongListResponse.Slot toSlot(SongListResult.Slot slot) {
    return new SongListResponse.Slot(
        slot.links().stream().map(SongController::toLink).toList(),
        slot.pending() == null
            ? null
            : new SongListResponse.Pending(slot.pending().commandType(), slot.pending().url()));
  }

  private static SongListResponse.Link toLink(SongListResult.Link link) {
    return new SongListResponse.Link(
        link.linkId(),
        link.platform(),
        link.url(),
        link.matchScore(),
        link.status(),
        link.lastVerifiedAt(),
        link.verifyDueAt(),
        link.verifyState(),
        link.platformDegraded());
  }

  /**
   * 곡 등재·교정·직접 등록 — <strong>즉시 반영</strong>이다.
   *
   * <p>{@code PUT}인 것은 계약이 (작품, 곡명) upsert라 셋이 같은 호출이기 때문이다. 같은 요청을 다시 보내도 결과가 같다.
   */
  @PutMapping(consumes = MediaType.APPLICATION_JSON_VALUE)
  public void saveSong(
      @PathVariable long animeId,
      @RequestBody SongSaveRequest request,
      @AuthenticatedAdmin String actorName) {
    songService.registerSong(
        new RegisterSongCommand(
            animeId,
            request.title(),
            request.artist(),
            request.kind(),
            request.episodeRange(),
            actorName));
  }

  /** 후보 승인 — 명령 적재라 <strong>즉시 반영이 아니다</strong>. 바디를 받지 않는다. */
  @PostMapping("/links/{linkId}/approve")
  public void approve(
      @PathVariable long animeId, @PathVariable UUID linkId, @AuthenticatedAdmin String actorName) {
    songService.approve(new ApproveSongLinkCommand(animeId, linkId, actorName));
  }

  /** 후보 반려 — 사유 입력이 없다(SD-5). 바디를 받지 않는다. */
  @PostMapping("/links/{linkId}/reject")
  public void reject(
      @PathVariable long animeId, @PathVariable UUID linkId, @AuthenticatedAdmin String actorName) {
    songService.reject(new RejectSongLinkCommand(animeId, linkId, actorName));
  }

  /** 수기 URL 등록 — 자리(곡×플랫폼)를 경로가 지목하고 주소만 본문으로 받는다. */
  @PutMapping(path = "/{songKey}/links/{platform}", consumes = MediaType.APPLICATION_JSON_VALUE)
  public void registerManualLink(
      @PathVariable long animeId,
      @PathVariable String songKey,
      @PathVariable String platform,
      @RequestBody ManualSongLinkRequest request,
      @AuthenticatedAdmin String actorName) {
    songService.registerManualLink(
        new RegisterManualSongLinkCommand(animeId, songKey, platform, request.url(), actorName));
  }

  /**
   * 수동 재확인 기록 — <strong>즉시 반영</strong>이다(FR-12). 바디를 받지 않는다.
   *
   * <p>재설정 일수는 링크의 플랫폼으로 서버가 정하므로 화면이 보낼 필드가 없다(SPEC §2).
   */
  @PostMapping("/links/{linkId}/verification")
  public void recordVerification(
      @PathVariable long animeId, @PathVariable UUID linkId, @AuthenticatedAdmin String actorName) {
    songService.recordVerification(
        new RecordSongLinkVerificationCommand(animeId, linkId, actorName));
  }

  /**
   * 그 자리의 미소화 판정 명령 <strong>전량</strong> 회수.
   *
   * <p>바디를 받지 않는다. 대상은 경로가 지목하고 회수에는 사유 입력이 없다 — 그 자리에서 「소화 대기를 푼다」는 한 가지 뜻뿐이다.
   */
  @DeleteMapping("/{songKey}/links/{platform}/commands")
  public void cancelSlotJudgments(
      @PathVariable long animeId,
      @PathVariable String songKey,
      @PathVariable String platform,
      @AuthenticatedAdmin String actorName) {
    songService.cancelSlotJudgments(
        new CancelSlotJudgmentsCommand(animeId, songKey, platform, actorName));
  }
}
