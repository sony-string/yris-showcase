package com.yris.admin.song.dto.api.external.response;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * 곡 목록 — <strong>전량</strong>이다. 필터·검색·쪽 나누기 파라미터가 없다(ARCH-FDH-141 §6 LD-2).
 *
 * <p>규모가 곡 십수 건·링크 수십 건이라(화면 시안 예시 — 곡 8·링크 14) 좁히기는 화면이 받은 배열 위에서 한다. 서버가 곡·링크·명령 세 표면을 한 응답으로
 * 결합하는 것은 화면의 재파생(곡명→슬러그)을 없애기 위해서다(SD-8).
 *
 * @param items 곡 행 전량 — 등록 실패 항목 머리(곡명순), 곡은 첫 등장 통산 오름차순·곡명 동률
 */
public record SongListResponse(List<SongRow> items) {

  /**
   * 곡 행 하나 — 곡 자산 또는 등록 실패 항목.
   *
   * <p>뷰 컬럼을 가공 없이 싣는다. {@code row_key}(식별자 축)는 싣지 않는다 — 화면이 행을 가리킬 일이 없다(조작은 전부 {@code
   * songKey}·{@code linkId}가 지목한다).
   *
   * @param issue 등록 실패 사유. 값이 있으면 실패 항목이고 {@code slots}가 없다
   * @param songKey 링크 뷰와의 결합 키 — 물질화 전 곡·실패 항목은 {@code null}이다(SPEC §3)
   * @param slots 실패 항목이면 {@code null}, 곡이면 YouTube·Spotify 두 자리 고정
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

  /** 자리 두 개 고정 — 링크 행이 0건인 자리도 빈 배열로 선다(빈 자리가 이 화면의 첫 처리 대상이다, SD-3). */
  public record Slots(Slot youtube, Slot spotify) {}

  /**
   * 자리(곡×플랫폼) 하나.
   *
   * @param links 그 자리의 링크 전량(전 상태) — 점수 내림차순, 동률은 {@code linkId} 덧댐
   * @param pending 소화를 기다리는 판정. 없으면 {@code null}
   */
  public record Slot(List<Link> links, Pending pending) {}

  /** 링크 행 하나 — 곡 행과 중복인 축(작품·곡 키·곡명·아티스트)을 뺀 9종을 가공 없이 싣는다. */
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

  /**
   * 적재한 판정 — 유형과, 수기 신규면 교정값의 URL.
   *
   * <p>명령 번호는 싣지 않는다 — 회수가 자리를 지목하므로 화면이 명령을 가리킬 일이 없다.
   */
  public record Pending(String commandType, String url) {}
}
