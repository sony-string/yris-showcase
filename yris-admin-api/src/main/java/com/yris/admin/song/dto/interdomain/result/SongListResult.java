package com.yris.admin.song.dto.interdomain.result;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * 곡 목록 조립 결과 — 곡·링크·명령 세 표면을 곡 단위로 결합한 것(ARCH-FDH-141 §6 LD-2).
 *
 * <p>정렬까지 여기서 확정돼 있다 — 두 뷰 모두 ORDER BY가 없어 순서는 서버가 정한다(ARCH §5).
 *
 * @param items 등록 실패 항목 머리(곡명순), 곡은 첫 등장 통산 오름차순·곡명 동률
 */
public record SongListResult(List<SongRow> items) {

  /**
   * 곡 행 하나 — 곡 자산 또는 등록 실패 항목.
   *
   * @param issue 등록 실패 사유. 값이 있으면 실패 항목이고 {@code slots}가 없다
   * @param songKey 링크 뷰와의 결합 키 — 물질화 전 곡·실패 항목은 {@code null}이다
   * @param slots 실패 항목이면 {@code null}, 곡이면 두 자리 고정
   */
  public record SongRow(
      long animeId,
      String title,
      String kind,
      String artist,
      Integer startOrdinal,
      Integer endOrdinal,
      String episodeRange,
      String provenance,
      String issue,
      String actorName,
      String songKey,
      Slots slots) {}

  /** 자리 두 개 고정 — 링크 0건인 자리도 빈 배열로 선다(SD-3). */
  public record Slots(Slot youtube, Slot spotify) {}

  /**
   * 자리(곡×플랫폼) 하나.
   *
   * @param links 그 자리의 링크 전량(전 상태) — 점수 내림차순, 동률은 {@code linkId} 덧댐
   * @param pending 소화를 기다리는 판정. 없으면 {@code null}
   */
  public record Slot(List<Link> links, Pending pending) {}

  /** 링크 행 하나 — 곡 행과 중복인 축을 뺀 9종. */
  public record Link(
      UUID linkId,
      String platform,
      String url,
      BigDecimal matchScore,
      String status,
      Instant lastVerifiedAt,
      Instant verifyDueAt,
      String verifyState,
      boolean platformDegraded) {}

  /** 적재한 판정 — 유형과, 수기 신규면 교정값의 URL. */
  public record Pending(String commandType, String url) {}
}
