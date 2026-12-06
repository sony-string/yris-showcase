package com.yris.cowatch.sync.repository;

import com.yris.cowatch.common.catalog.OttProvider;

/**
 * 동기화 스크립트 인자 — 쓰지 않는 칸은 null이고 빈 문자열로 넘어간다(SPEC §5.2).
 *
 * @param roomId 방
 * @param kind {@code report}·{@code silence}·{@code host-changed}
 * @param reporter 보고자 uid(보고만)
 * @param hostVersion 보고의 방장 버전(보고) 또는 사건 방장 버전(교체)
 * @param seq 보고 순번(보고만)
 * @param cowatchEpisodeId 보고자가 아는 방 회차(보고만)
 * @param positionMs 방장 탭 위치(보고만)
 * @param status 보고 재생 상태(보고만)
 * @param cause 보고 원인(보고만)
 * @param readScore 읽은 예약 점수(침묵만)
 * @param nextEpisodeJson 다음 회차 JSON({@code cause} {@code episode}만)
 * @param intervals 보고 간격 넷과 교체 직후 횟수
 * @param recheckMs 다시 잡는 간격 — 침묵 처리·교체 뒤 침묵 예약
 * @param loaded 부하 단계인지
 * @param provider 보고 OTT(보고만) — 싱크 상태 {@code provider}(없으면 {@code NETFLIX})와 다르면 스크립트가 {@code
 *     provider-mismatch}로 버린다. 보고가 아니면 null
 */
public record SyncOpArgs(
    String roomId,
    String kind,
    String reporter,
    Long hostVersion,
    Long seq,
    Long cowatchEpisodeId,
    Long positionMs,
    String status,
    String cause,
    String readScore,
    String nextEpisodeJson,
    Intervals intervals,
    long recheckMs,
    boolean loaded,
    OttProvider provider) {

  /**
   * 보고 간격(SPEC §5.7).
   *
   * @param playingMs 재생 중
   * @param idleMs 그 밖(준비중·멈춤·버퍼링·광고)
   * @param fastMs 교체 직후
   * @param loadMs 부하 단계의 하한
   * @param fastCount 교체 직후 횟수
   */
  public record Intervals(long playingMs, long idleMs, long fastMs, long loadMs, int fastCount) {}
}
