package com.yris.admin.curation.service;

import com.yris.admin.crossdb.core.repository.CurationReleaseEventRepository;
import com.yris.admin.crossdb.core.repository.CurationReleaseEventRepository.ReleaseEventRow;
import com.yris.admin.curation.dto.interdomain.result.CurationReleasesResult;
import java.util.ArrayList;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * 게시 이력의 읽기 경계 — 최근 상한 건을 읽어 스냅샷을 응답 축으로 푼다.
 *
 * <p>스냅샷은 넓게 저장돼 있고(슬러그·영문 제목까지) 응답은 이력 카드가 그리는 축만 낸다 — 섹션 식별자(불러오기 재료)·한국어 제목·순서.
 */
@Service
@RequiredArgsConstructor
@Transactional(transactionManager = "coreTransactionManager", readOnly = true)
public class CurationReleaseReader {

  private final CurationReleaseEventRepository curationReleaseEventRepository;
  private final ObjectMapper objectMapper;

  public CurationReleasesResult recent() {
    return new CurationReleasesResult(
        curationReleaseEventRepository.findRecentRows().stream().map(this::toEvent).toList());
  }

  private CurationReleasesResult.Event toEvent(ReleaseEventRow row) {
    return new CurationReleasesResult.Event(
        row.getEventId(),
        row.getAppliedAt(),
        row.getActorName(),
        composition(row.getComposition()));
  }

  private List<CurationReleasesResult.Entry> composition(String json) {
    JsonNode array = objectMapper.readTree(json);
    List<CurationReleasesResult.Entry> entries = new ArrayList<>(array.size());
    for (JsonNode node : array) {
      entries.add(
          new CurationReleasesResult.Entry(
              node.path("section_id").asLong(),
              node.path("title_ko").asString(),
              node.path("display_order").asInt()));
    }
    return entries;
  }
}
