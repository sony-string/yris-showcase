package com.yris.admin.subtitlemapping.service;

import com.yris.admin.crossdb.guidegen.entity.AnimeSeasonAxisView;
import com.yris.admin.crossdb.guidegen.entity.SubtitleAbsenceQueueView;
import com.yris.admin.crossdb.guidegen.entity.SubtitleMappingView;
import com.yris.admin.subtitlemapping.dto.interdomain.command.MapSubtitleFileCommand;
import com.yris.admin.subtitlemapping.dto.interdomain.result.SubtitleMappingStatusResult;
import com.yris.admin.subtitlemapping.dto.interdomain.result.SubtitleMappingStatusResult.Absence;
import com.yris.admin.subtitlemapping.dto.interdomain.result.SubtitleMappingStatusResult.Row;
import com.yris.admin.subtitlemapping.dto.interdomain.result.SubtitleMappingStatusResult.RowStatus;
import com.yris.admin.subtitlemapping.exception.SubtitleMappingException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.SortedSet;
import java.util.TreeSet;
import org.springframework.stereotype.Service;

/**
 * 회차 축 조립과 행 상태 판정을 하는 <strong>단 한 곳</strong>(ARCH §6 D-1).
 *
 * <p>표면 3개(시즌 축·매핑·부재 의심)를 접어 행마다 상태를 판정한다. 화면이 표면을 받아 스스로 접으면 비교 규칙이 벌어진다 — 형제 탭과 같은 규율이다.
 *
 * <p>쓰기는 선검증 없이 계약으로 곧장 간다 — 주소 값 검증도 작품 실존 선검사도 두지 않는다. 같은 규칙을 두 벌 유지하지 않고, 거부는 계약의 사유 원문 그대로 화면에
 * 노출된다(FR-5).
 */
@Service
public class SubtitleMappingService {

  /** 계약의 수기 유래 값 — 이 값이 하나라도 있으면 그 회차는 수기가 이긴다(ARCH §4). */
  private static final String CHANNEL_MANUAL = "manual";

  private final SubtitleMappingContractGateway contractGateway;

  public SubtitleMappingService(SubtitleMappingContractGateway contractGateway) {
    this.contractGateway = contractGateway;
  }

  /**
   * 회차 축 자막 매핑 현황 전량 — 통산 회차 오름차순(서버 페이지네이션 없음, ARCH §6 D-4).
   *
   * @throws SubtitleMappingException 등록 표면에 그 작품이 없으면 {@code not-found}. 등록됐으나 축이 비면 오류가 아니라 빈
   *     축이다(US-1.8)
   */
  public SubtitleMappingStatusResult mappingStatus(long animeId) {
    if (!contractGateway.isRegistered(animeId)) {
      throw SubtitleMappingException.notFound("등록 표면에 그 작품이 없다: " + animeId);
    }

    List<SubtitleMappingView> mappings = contractGateway.findMappings(animeId);
    List<SubtitleAbsenceQueueView> absences = contractGateway.findAbsences(animeId);
    SortedSet<Integer> ordinals = axisOrdinals(contractGateway.findSeasonAxis(animeId));

    // 확정 대기(통산 회차 NULL) 행은 모수 밖이고(ARCH §4), 축 밖 회차 행은 아래 조립이 조회하지 않아 자연히 빠진다(FR-1).
    Map<Integer, List<SubtitleMappingView>> mappingsByOrdinal = new LinkedHashMap<>();
    for (SubtitleMappingView mapping : mappings) {
      if (mapping.getEpisodeOrdinal() != null) {
        mappingsByOrdinal
            .computeIfAbsent(mapping.getEpisodeOrdinal(), ordinal -> new ArrayList<>())
            .add(mapping);
      }
    }
    Map<Integer, SubtitleAbsenceQueueView> absenceByOrdinal = new LinkedHashMap<>();
    for (SubtitleAbsenceQueueView absence : absences) {
      absenceByOrdinal.putIfAbsent(absence.getEpisodeOrdinal(), absence);
    }

    List<Row> rows = new ArrayList<>(ordinals.size());
    int unmappedCount = 0;
    for (int ordinal : ordinals) {
      Row row =
          toRow(
              ordinal,
              mappingsByOrdinal.getOrDefault(ordinal, List.of()),
              absenceByOrdinal.get(ordinal));
      if (row.status() == RowStatus.none || row.status() == RowStatus.absence_suspected) {
        unmappedCount++;
      }
      rows.add(row);
    }

    return new SubtitleMappingStatusResult(
        observedSource(mappings, absences), ordinals.size(), unmappedCount, rows);
  }

  /** 주소 직접 매핑·재매핑 — 반영 확인은 화면의 무효화 재조회다(즉시 쓰기, 소화 대기 없음). */
  public void mapSubtitleFile(MapSubtitleFileCommand command) {
    contractGateway.mapSubtitleFile(
        command.animeId(), command.episodeOrdinal(), command.fileUrl(), command.actorName());
  }

  /** 시즌별 통산 구간의 합집합 — 오름차순 회차 집합이다(FR-1의 「처리 대상 회차 축」). */
  private static SortedSet<Integer> axisOrdinals(List<AnimeSeasonAxisView> spans) {
    SortedSet<Integer> ordinals = new TreeSet<>();
    for (AnimeSeasonAxisView span : spans) {
      for (int ordinal = span.getFirstOrdinal(); ordinal <= span.getLastOrdinal(); ordinal++) {
        ordinals.add(ordinal);
      }
    }
    return ordinals;
  }

  /**
   * 행 하나의 상태 판정(SPEC §2 규칙 그대로).
   *
   * <p>매핑이 있으면 붙음이고, 부재 의심과 동시에 있어도 붙음이 이긴다 — 자막이 붙었으니 부재가 더는 참이 아니라는 FR-4와 같은 규율이다. 이때 부재 필드는 싣지
   * 않는다.
   */
  private static Row toRow(
      int ordinal, List<SubtitleMappingView> rowMappings, SubtitleAbsenceQueueView absence) {
    if (!rowMappings.isEmpty()) {
      List<SubtitleMappingView> manualRows =
          rowMappings.stream()
              .filter(mapping -> CHANNEL_MANUAL.equals(mapping.getCorrectionChannel()))
              .toList();
      // 대표는 판정 우선순위(수기>자동)로 고르고, 같은 유래끼리는 게이트웨이 정렬(엔트리·파일 오름차순)의 첫 행이다(§2).
      SubtitleMappingView representative =
          manualRows.isEmpty() ? rowMappings.getFirst() : manualRows.getFirst();
      RowStatus status = manualRows.isEmpty() ? RowStatus.auto : RowStatus.manual;
      return new Row(
          ordinal,
          status,
          representative.getFile(),
          representative.getFileUrl(),
          representative.getEntry(),
          representative.getEntryUrl(),
          rowMappings.size(),
          null);
    }
    if (absence != null) {
      return new Row(
          ordinal,
          RowStatus.absence_suspected,
          null,
          null,
          null,
          null,
          0,
          new Absence(
              absence.getCandidateCount(),
              absence.getMarker(),
              absence.getSourceEntry(),
              absence.getSourceEntryUrl()));
    }
    return new Row(ordinal, RowStatus.none, null, null, null, null, 0, null);
  }

  /** 매핑·부재 행에서 관측된 소스 어댑터 이름 — 행이 없으면 {@code null}이다(§3). */
  private static String observedSource(
      List<SubtitleMappingView> mappings, List<SubtitleAbsenceQueueView> absences) {
    if (!mappings.isEmpty()) {
      return mappings.getFirst().getSource();
    }
    if (!absences.isEmpty()) {
      return absences.getFirst().getSource();
    }
    return null;
  }
}
