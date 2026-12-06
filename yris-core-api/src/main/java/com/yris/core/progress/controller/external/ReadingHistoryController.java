package com.yris.core.progress.controller.external;

import com.yris.core.common.exception.InvalidRequestException;
import com.yris.core.common.security.AuthenticatedUser;
import com.yris.core.progress.dto.api.external.request.ReadingHistorySyncRequest;
import com.yris.core.progress.dto.api.external.request.ReadingHistorySyncRequest.AxisEntryRequest;
import com.yris.core.progress.dto.api.external.response.ReadingHistoryResponse;
import com.yris.core.progress.dto.api.external.response.ReadingHistoryResponse.AxisState;
import com.yris.core.progress.dto.api.external.response.ReadingHistoryResponse.EpisodePosition;
import com.yris.core.progress.dto.api.external.response.ReadingHistoryResponse.Item;
import com.yris.core.progress.dto.api.external.response.ReadingHistoryResponse.Title;
import com.yris.core.progress.dto.api.external.response.ReadingHistorySyncResponse;
import com.yris.core.progress.dto.api.external.response.ReadingHistorySyncResponse.SkippedItem;
import com.yris.core.progress.dto.interdomain.command.SyncReadingHistoryCommand;
import com.yris.core.progress.dto.interdomain.command.SyncReadingHistoryCommand.AxisEntry;
import com.yris.core.progress.dto.interdomain.query.ReadingHistoryQuery;
import com.yris.core.progress.dto.interdomain.result.ReadingHistoryResult;
import com.yris.core.progress.dto.interdomain.result.ReadingHistorySyncResult;
import com.yris.core.progress.service.ReadingHistoryService;
import jakarta.validation.Valid;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 두 축 통합 조회와 동기화 (FR-11 · FR-15).
 *
 * <p>이 컨트롤러가 로컬 스키마(문자열 키·epoch ms)를 도메인 타입으로 바꾸는 <b>유일한 경계</b>다 — 안쪽은 {@code Long}·{@code
 * Instant}만 다룬다.
 */
@RestController
@RequestMapping("/v1/users/me/reading-history")
@RequiredArgsConstructor
public class ReadingHistoryController {

  private final ReadingHistoryService readingHistoryService;

  /** 이어보기 입력 겸 동기화 전 서버 상태 — 전량 반환(§6 D-8). 두 축이 비면 빈 목록이다(404 아님). */
  @GetMapping
  public ReadingHistoryResponse find(@AuthenticatedUser Long userId) {
    return toResponse(readingHistoryService.find(new ReadingHistoryQuery(userId)));
  }

  /** 로컬 스냅샷 업로드 → 서버 병합 → 병합 후 상태 + 제외 목록(SD-12). */
  @PostMapping("/sync")
  public ReadingHistorySyncResponse sync(
      @AuthenticatedUser Long userId, @Valid @RequestBody ReadingHistorySyncRequest request) {
    ReadingHistorySyncResult result = readingHistoryService.sync(toCommand(userId, request));
    return new ReadingHistorySyncResponse(
        toResponse(result.history()).items(),
        result.skipped().stream()
            .map(
                skipped ->
                    new SkippedItem(
                        skipped.axis().code(),
                        skipped.animeId(),
                        skipped.season(),
                        skipped.episode(),
                        skipped.reason().code()))
            .toList());
  }

  /**
   * 스냅샷을 도메인 명령으로 바꾼다.
   *
   * <p>{@code v} 검사가 Bean Validation이 아니라 여기 있는 이유: "1이어야 한다"는 값 제약이 아니라 <b>지원 스키마 판정</b>이라 메시지가
   * 달라야 하고, 지원 버전이 늘면 애너테이션이 아니라 이 판정이 바뀐다.
   */
  private SyncReadingHistoryCommand toCommand(Long userId, ReadingHistorySyncRequest request) {
    if (request.v() != ReadingHistorySyncRequest.SUPPORTED_VERSION) {
      throw new InvalidRequestException("지원하지 않는 로컬 스키마 버전입니다: v=%d".formatted(request.v()));
    }
    return new SyncReadingHistoryCommand(
        userId, toEntries(request.progress()), toEntries(request.recentView()));
  }

  /**
   * 작품별 맵을 축별 목록으로 편다.
   *
   * <p>작품 id 오름차순으로 정렬하는 것은 <b>제외 목록의 순서를 결정적으로</b> 만들기 위해서다 — JSON 객체의 키 순서에 응답이 흔들리면 FE 표시와 테스트가
   * 재현되지 않는다.
   */
  private List<AxisEntry> toEntries(Map<String, AxisEntryRequest> axis) {
    return axis.entrySet().stream()
        .map(
            entry ->
                new AxisEntry(
                    animeId(entry.getKey()),
                    entry.getValue().season(),
                    entry.getValue().episode(),
                    Instant.ofEpochMilli(entry.getValue().updatedAt())))
        .sorted(Comparator.comparingLong(AxisEntry::animeId))
        .toList();
  }

  /** 맵 키는 JSON 객체 키라 문자열이다 — 작품 id로 읽히지 않으면 형식 위반(400)이다. */
  private long animeId(String key) {
    try {
      long animeId = Long.parseLong(key);
      if (animeId <= 0) {
        throw new InvalidRequestException("작품 id는 양수여야 합니다: %s".formatted(key));
      }
      return animeId;
    } catch (NumberFormatException notANumber) {
      throw new InvalidRequestException("작품 id로 읽을 수 없는 키입니다: %s".formatted(key));
    }
  }

  private ReadingHistoryResponse toResponse(ReadingHistoryResult result) {
    return new ReadingHistoryResponse(
        result.items().stream()
            .map(
                item ->
                    new Item(
                        item.animeId(),
                        new Title(item.titleKo(), item.titleEn()),
                        new EpisodePosition(item.landing().season(), item.landing().episode()),
                        axisState(item.progress()),
                        axisState(item.recentView())))
            .toList());
  }

  private AxisState axisState(ReadingHistoryResult.AxisPoint point) {
    return point == null ? null : new AxisState(point.season(), point.episode(), point.updatedAt());
  }
}
