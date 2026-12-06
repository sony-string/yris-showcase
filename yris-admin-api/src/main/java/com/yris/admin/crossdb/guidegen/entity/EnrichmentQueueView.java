package com.yris.admin.crossdb.guidegen.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.Immutable;

/**
 * {@code contract.v_enrichment_queue} — 자동 승격 조건을 통과하지 못해 사람 판단으로 넘어온 보강 후보 하나.
 *
 * <p>모수는 사람 판단 대기 상태인 후보뿐이라 <strong>모든 행이 같은 대기 상태</strong>다. 계약이 상태 열을 일부러 빼 놓았고, 그래서 「승격 요청함 · 반영
 * 대기」 같은 판정 축은 저장된 값이 아니라 읽는 쪽이 명령 표면과 맞춰 만든다.
 *
 * <p><strong>컬럼 18종을 전부 매핑한다.</strong> 카드 하나가 「승격 버튼이 무엇을 확정하는가」를 말하려면 조건 판정 5종만으로는 모자라고, 본문·구조
 * 전량·인용 앵커·하네스 지적이 함께 서야 한다. 응답이 싣지 않는 작품 축까지 매핑하는 것은 그 값이 좁히기의 축이기 때문이다.
 *
 * <p>{@code @Immutable}·{@code @Id} 규율의 근거는 {@link OnboardingRegistrationView}에 있다 — 후보 하나가 곧 한 행이라
 * 식별자가 좁힘 없이 유일하다.
 *
 * <p>{@code jsonb} 세 칸은 {@link AdminActivityView}와 같은 이유로 <strong>원문 문자열</strong>로 든다 — 읽기 전용이라
 * 그것으로 충분하고, 서버가 형태를 다시 정의하면 계약이 키를 하나 더할 때 응답이 조용히 낡는다. 자바 배열로 받는 배열 컬럼의 선례는 {@link
 * OnboardingRegistrationView#getBlockSelection()}이다.
 */
@Entity
@Immutable
@Table(name = "v_enrichment_queue", schema = "contract")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class EnrichmentQueueView {

  /** 후보의 고유 식별자 — 승격·반려·회수가 이 값 하나로 대상을 지목한다. */
  @Id
  @Column(name = "candidate_id")
  private UUID candidateId;

  /** 이 후보가 속한 작품 — 좁히기의 축이고 응답에는 싣지 않는다(경로가 이미 말한다). */
  @Column(name = "anime_id", nullable = false)
  private Long animeId;

  /** 후보의 근거가 나온 통산 회차 번호 — 목록의 기본 정렬 축이다. */
  @Column(name = "episode_n", nullable = false)
  private Integer episodeN;

  /**
   * 승격되면 들어갈 가이드 블록 종류.
   *
   * <p>닫힌 열거로 받지 않는다 — 계약이 종류를 하나 더하는 순간 어드민이 <strong>정상 데이터를 읽다가 터진다</strong>. 표시 매핑은 화면이 하고 미지값은
   * 계약값 원문 그대로 그린다.
   */
  @Column(name = "block_type", nullable = false)
  private String blockType;

  /** 후보에 매겨진 0~1 사이 신뢰도. 점수를 매기지 못한 후보는 비어 있다. */
  @Column(name = "confidence_score")
  private BigDecimal confidenceScore;

  /** 수용 조건 ① — 자막 줄 인용이 기계적으로 검증됐는가. */
  @Column(name = "condition_line_cite", nullable = false)
  private boolean conditionLineCite;

  /** 수용 조건 ② — 신뢰도가 판정 당시 임계값 이상이었는가. */
  @Column(name = "condition_confidence", nullable = false)
  private boolean conditionConfidence;

  /** 수용 조건 ③ — 경계 이후 내용이 새어 들었다는 표시가 없었는가. */
  @Column(name = "condition_no_forward_bleed", nullable = false)
  private boolean conditionNoForwardBleed;

  /** 수용 조건 ④ — 자동 검증 하네스의 본문 추가 검사를 통과했는가. */
  @Column(name = "condition_harness", nullable = false)
  private boolean conditionHarness;

  /** 수용 조건 ⑤ — 이 후보가 새로운 인물·용어를 만들어 내지 않았는가. */
  @Column(name = "condition_no_new_entity", nullable = false)
  private boolean conditionNoNewEntity;

  /**
   * 승격하면 그대로 본문이 되는 제안 문장.
   *
   * <p>구조가 깨져 본문 키가 없으면 <strong>빈 문자열</strong>이다. 계약이 {@code null}을 쓰지 않으므로 「본문이 없다」와 「조회가 실패했다」가
   * 값으로 갈리지 않는다 — 그 빈 문자열을 서버가 {@code null}로 접으면 화면이 없는 사실을 만든다.
   */
  @Column(name = "candidate_content", nullable = false)
  private String candidateContent;

  /** 후보의 구조 본문 전량 — 승격 시 저장되는 값 그대로다. 원문을 그대로 나른다. */
  @Column(name = "candidate_payload", nullable = false)
  private String candidatePayload;

  /** 근거가 된 자막 줄 번호 목록. 자막 원문은 보관하지 않으므로 남는 근거가 이 번호뿐이다. */
  @Column(name = "citation_lines", nullable = false)
  private Integer[] citationLines;

  /** 후보가 참조하는 기존 인물·용어 키 목록 — 조건 ⑤가 걸린 자리를 가리킨다. 원문을 그대로 나른다. */
  @Column(name = "entity_refs", nullable = false)
  private String entityRefs;

  /** 판정 당시 적용된 신뢰도 임계값. 후보마다 다를 수 있고 기록이 없으면 비어 있다. */
  @Column(name = "threshold_t")
  private BigDecimal thresholdT;

  /** 하네스가 멈춘 사유. 하네스를 돌리지 않았으면 비어 있다. 블록 종류와 같은 이유로 문자열이다. */
  @Column(name = "harness_stop_reason")
  private String harnessStopReason;

  /** 하네스가 남긴 지적 목록 — 무엇을 고쳐야 조건 ④를 통과하는지 알려 준다. 원문을 그대로 나른다. */
  @Column(name = "harness_findings", nullable = false)
  private String harnessFindings;

  /** 대상 회차의 사람이 읽는 제목. 회차명을 아직 못 구했으면 비어 있다. */
  @Column(name = "target_label")
  private String targetLabel;

  /**
   * 인용 줄 번호를 불변 목록으로 낸다.
   *
   * <p>배열을 그대로 내주면 호출부가 계약 값을 고칠 수 있다 — 읽기 전용 표면에서 그 여지를 남기지 않는다({@link
   * OnboardingRegistrationView#getBlockSelection()}과 같은 규율).
   *
   * @return 매핑된 값이 없으면 빈 목록. 계약상 {@code NOT NULL}이라 빈 배열이 「인용 0건」이다
   */
  public List<Integer> getCitationLines() {
    return citationLines == null ? List.of() : List.of(citationLines);
  }
}
