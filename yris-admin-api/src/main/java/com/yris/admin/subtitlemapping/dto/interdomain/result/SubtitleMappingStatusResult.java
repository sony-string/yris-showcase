package com.yris.admin.subtitlemapping.dto.interdomain.result;

import java.util.List;

/**
 * 회차 축 자막 매핑 현황 — 표면 3개(시즌 축·매핑·부재 의심)를 서버가 접은 결과다.
 *
 * <p>행 상태는 저장 컬럼이 아니라 <strong>조회 시점 판정</strong>이다(ARCH §4). 화면은 판정된 행을 받을 뿐 표면을 대조해 상태를 만들지 않는다 —
 * 판정 규칙이 두 벌이 되면 화면마다 다른 배지가 뜬다(ARCH §6 D-1).
 *
 * @param source 매핑·부재 행에서 관측된 소스 어댑터 이름. 행이 없으면 {@code null}
 * @param axisSize 회차 축 크기 — 시즌별 통산 구간 합집합의 회차 수
 * @param unmappedCount 붙은 매핑이 없는 회차 수({@code none} + {@code absence_suspected})
 * @param rows 통산 회차 오름차순 전량 — 서버 페이지네이션 없음(ARCH §6 D-4)
 */
public record SubtitleMappingStatusResult(
    String source, int axisSize, int unmappedCount, List<Row> rows) {

  /** 행 상태 — 와이어에 슬러그 그대로 나가는 값이라 상수도 소문자다({@code ProviderStatus} 전례). */
  public enum RowStatus {
    auto,
    manual,
    none,
    absence_suspected
  }

  /**
   * 회차 한 행.
   *
   * <p>계약이 빈 문자열로 주는 값은 <strong>변환 없이 그대로</strong> 나른다 — 값 부재를 정상 상태로 표기하는 것은 화면 몫이다(FR-6).
   *
   * @param episodeOrdinal 통산 회차
   * @param status 판정된 상태(§2 판정 규칙)
   * @param file 대표 매핑 행의 파일명 — 붙음일 때만, 아니면 {@code null}
   * @param fileUrl 사람이 매단 주소 — 수기 유래만 실린다(자동 행은 계약상 {@code null} 고정)
   * @param entry 대표 행의 엔트리(시즌 폴더) — 붙음일 때만
   * @param entryUrl 엔트리 링크 — 대응 미영속이면 {@code null}
   * @param fileCount 그 회차의 매핑 행 수 — 2 이상 = 대표 외 파일 존재
   * @param absence {@code absence_suspected}일 때만 객체, 그 외 {@code null} — 매핑과 부재가 동시에 있으면 붙음이
   *     이기므로(FR-4) 이 값은 싣지 않는다
   */
  public record Row(
      int episodeOrdinal,
      RowStatus status,
      String file,
      String fileUrl,
      String entry,
      String entryUrl,
      int fileCount,
      Absence absence) {}

  /**
   * 부재 의심 행의 보조 값 — 후보 파일 수·판단 사유·소스 엔트리 링크.
   *
   * <p>링크 부재(빈 문자열)는 정상 상태다(계약 §3.6) — 엉뚱한 시즌 폴더로 보내느니 비운다.
   */
  public record Absence(
      int candidateCount, String marker, String sourceEntry, String sourceEntryUrl) {}
}
