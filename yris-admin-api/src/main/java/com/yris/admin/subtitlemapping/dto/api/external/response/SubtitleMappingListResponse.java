package com.yris.admin.subtitlemapping.dto.api.external.response;

import java.util.List;

/**
 * 회차 축 자막 매핑 현황 응답 — SPEC §3 스키마 그대로.
 *
 * <p>service 반환 타입을 그대로 내리지 않고 여기서 한 번 옮긴다. 웹 경계와 도메인 경계를 같은 타입으로 쓰면 필드 이름 하나가 두 계약을 동시에 바꾸고, 구조 룰이
 * 그 결합을 막는다({@code backend-module.md} 룰 1).
 *
 * <p>계약이 빈 문자열로 주는 값(marker·sourceEntry·sourceEntryUrl)은 <strong>변환 없이 그대로</strong> 나간다 — 값 부재를 정상
 * 상태로 표기하는 것은 화면 몫이다(FR-6).
 *
 * @param source 매핑·부재 행에서 관측된 소스 어댑터 이름. 행이 없으면 {@code null}
 * @param axisSize 회차 축 크기(통산 구간 합집합의 회차 수)
 * @param unmappedCount 붙은 매핑이 없는 회차 수({@code none} + {@code absence_suspected})
 * @param rows 통산 회차 오름차순 전량
 */
public record SubtitleMappingListResponse(
    String source, int axisSize, int unmappedCount, List<Row> rows) {

  /**
   * 회차 한 행 — 상태는 서버가 판정한 값이고 화면은 표면을 대조하지 않는다(ARCH §6 D-1).
   *
   * <p>{@code status}는 {@code "auto"}·{@code "manual"}·{@code "none"}·{@code "absence_suspected"}
   * 넷뿐이다 — 와이어 값은 소문자 그대로다(기존 관례).
   */
  public record Row(
      int episodeOrdinal,
      String status,
      String file,
      String fileUrl,
      String entry,
      String entryUrl,
      int fileCount,
      Absence absence) {}

  /** 부재 의심 행의 보조 값 — {@code status}가 {@code absence_suspected}일 때만 실리고 그 외 {@code null}이다. */
  public record Absence(
      int candidateCount, String marker, String sourceEntry, String sourceEntryUrl) {}
}
