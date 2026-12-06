package com.yris.admin.enrichment.dto.interdomain.result;

import java.math.BigDecimal;
import java.util.List;

/**
 * 대기 후보 한 쪽 — 카드 재료와 서버가 만든 판정 축.
 *
 * @param items 이 쪽의 후보. 범위 밖 쪽이면 비어 있고 그것도 정상 응답이다
 * @param page 1부터 세는 현재 쪽 번호
 * @param size 접힌 실효 쪽 크기 — 요청값이 아니라 서버가 실제로 자른 값이다
 * @param totalCount 좁힌 뒤의 전체 건수. 0이 곧 「큐가 실제로 비었다」이고, 조회 실패는 상태코드로 갈린다
 */
public record EnrichmentCandidatePageResult(List<Row> items, int page, int size, long totalCount) {

  public EnrichmentCandidatePageResult {
    items = items == null ? List.of() : List.copyOf(items);
  }

  /**
   * 후보 한 줄 — 계약 뷰 컬럼 16종에 지목 키와 판정 축 하나를 더한 18칸.
   *
   * <p>작품 축은 싣지 않는다(경로가 이미 말한다). <strong>명령 번호도 싣지 않는다</strong> — 지목 축이 언제나 후보이기 때문이다.
   *
   * <p><strong>빈 값을 뭉치지 않는다.</strong> {@code null}은 {@code null}로, 빈 문자열은 빈 문자열로, 빈 배열은 빈 배열로 간다.
   * 여덟 갈래의 뜻을 가르는 것은 화면 몫이고, 서버가 하나로 접으면 화면이 없는 사실을 만든다.
   *
   * @param candidateId 조작의 지목 키
   * @param candidatePayload 구조 본문 전량의 JSON 원문 — 응답이 JSON 값으로 되살린다
   * @param entityRefs 참조 엔티티 키 목록의 JSON 원문
   * @param harnessFindings 하네스 지적 목록의 JSON 원문
   * @param decision 판정 축 — {@code none}·{@code promote}·{@code reject} 셋 중 하나
   */
  public record Row(
      String candidateId,
      int episodeN,
      String targetLabel,
      String blockType,
      BigDecimal confidenceScore,
      BigDecimal thresholdT,
      String candidateContent,
      String candidatePayload,
      List<Integer> citationLines,
      String entityRefs,
      boolean conditionLineCite,
      boolean conditionConfidence,
      boolean conditionNoForwardBleed,
      boolean conditionHarness,
      boolean conditionNoNewEntity,
      String harnessStopReason,
      String harnessFindings,
      String decision) {

    public Row {
      citationLines = citationLines == null ? List.of() : List.copyOf(citationLines);
    }
  }
}
