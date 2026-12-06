package com.yris.admin.enrichment.dto.api.external.response;

import com.fasterxml.jackson.annotation.JsonRawValue;
import java.math.BigDecimal;
import java.util.List;

/**
 * 후보 카드 한 줄 — 계약 뷰 컬럼 16종 + 지목 키 + 판정 축 = 18칸.
 *
 * <p>쪽 봉투는 공용 {@code PageResponse}를 그대로 쓴다. 목록마다 자기 봉투를 만들면 화면이 목록 수만큼 다른 형태를 읽게 된다.
 *
 * <p>{@code jsonb} 세 칸은 <strong>JSON 값 그대로</strong> 싣는다({@code @JsonRawValue}) — 화면이 문자열을 다시 파싱하지
 * 않게. 서버가 DTO로 다시 정의하지 않는 것도 같은 자리의 규율이다: 계약이 키를 하나 더할 때 응답이 조용히 낡는다.
 *
 * <p>블록 종류와 하네스 정지 사유를 닫힌 타입이 아니라 문자열로 나른다. 어휘의 소유자는 파이프라인이고, 값이 하나 늘어나는 순간 어드민이 정상 데이터를 읽다가 터지는
 * 쪽으로 실패한다 — 표시 매핑은 화면이 하고 미지값은 계약값 원문 그대로 그린다.
 *
 * @param candidateId 조작의 지목 키. 작품 축과 명령 번호는 싣지 않는다
 * @param candidatePayload 구조 본문 전량 — JSON 값 그대로
 * @param entityRefs 참조 엔티티 키 목록 — JSON 값 그대로
 * @param harnessFindings 하네스 지적 목록 — JSON 값 그대로
 * @param decision 판정 축. {@code none}·{@code promote}·{@code reject} 셋이며 적재 요청의 판정값과 같은 어휘다
 */
public record EnrichmentCandidateResponse(
    String candidateId,
    int episodeN,
    String targetLabel,
    String blockType,
    BigDecimal confidenceScore,
    BigDecimal thresholdT,
    String candidateContent,
    @JsonRawValue String candidatePayload,
    List<Integer> citationLines,
    @JsonRawValue String entityRefs,
    boolean conditionLineCite,
    boolean conditionConfidence,
    boolean conditionNoForwardBleed,
    boolean conditionHarness,
    boolean conditionNoNewEntity,
    String harnessStopReason,
    @JsonRawValue String harnessFindings,
    String decision) {}
