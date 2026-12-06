package com.yris.admin.crossdb.guidegen.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Table;
import java.util.List;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.Immutable;

/**
 * {@code contract.v_delta_field_rule} — 원천 사실 한 필드의 <strong>고치기 규칙</strong>(블록 × 항목 경로 × 필드).
 *
 * <p>사실 목록의 고치기 폼은 이 규칙으로 칸을 그리고, 쓰기 검사도 같은 규칙으로 값을 거른다. 규칙의 정본은 파이프라인의 추출 어휘이고 어드민은 사본을 두지 않는다 —
 * 사본을 두면 파이프라인이 닫힌 값을 하나 늘린 순간 화면이 정상 값을 거절한다.
 *
 * <p>항목 경로는 사실 안 경로에서 숫자 마디를 뺀 것이고 빈 문자열이 사실 최상위다. 세 값이 논리 키({@link DeltaFieldRuleViewId})이고 원천 표의
 * 기본 키라 유일성이 깨지지 않는다. {@code @Immutable}·{@code @Id} 규율의 근거는 {@link OnboardingRegistrationView}에
 * 있다.
 */
@Entity
@Immutable
@Table(name = "v_delta_field_rule", schema = "contract")
@IdClass(DeltaFieldRuleViewId.class)
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class DeltaFieldRuleView {

  @Id
  @Column(name = "block_type")
  private String blockType;

  /** 숫자 마디를 뺀 항목 경로 — 빈 문자열이 사실 최상위다. */
  @Id
  @Column(name = "item_path")
  private String itemPath;

  @Id
  @Column(name = "field")
  private String field;

  /** 값 종류 — 글·글 목록·닫힌 값 하나·닫힌 값 여럿·참거짓·참조·항목 배열·코드 소유 중 하나. 계약 값 그대로 나른다. */
  @Column(name = "value_kind")
  private String valueKind;

  /** 닫힌 값의 허용 목록. 닫힌 종류가 아니면 빈 배열이다. */
  @Column(name = "allowed_values")
  private String[] allowedValues;

  /** 허용 값마다 한국어 이름표 — 허용 목록과 같은 순서·같은 길이다. */
  @Column(name = "allowed_labels_ko")
  private String[] allowedLabelsKo;

  /** 빈 글·빈 목록을 받는가. */
  @Column(name = "allow_empty")
  private boolean allowEmpty;

  /** 목록·배열의 하한. 없으면 하한이 없다. */
  @Column(name = "min_items")
  private Integer minItems;

  /** 목록·배열의 상한. 없으면 상한이 없다. */
  @Column(name = "max_items")
  private Integer maxItems;

  /** 그 항목의 주제어 칸인가 — 고치면 대상 이름표가 바뀐다. */
  @Column(name = "topic")
  private boolean topic;

  /** 한국어 필드 이름표. 화면에 그리지 않는 칸(참조 식별자·코드 소유)은 비어 있다. */
  @Column(name = "label_ko")
  private String labelKo;

  /** 블록 안 정렬 순서. */
  @Column(name = "sort_order")
  private int sortOrder;

  /** 사실 목록에서 고칠 수 있는 종류인가 — 계약이 값 종류에서 산출한다. */
  @Column(name = "editable")
  private boolean editable;

  /** 허용 값 목록 — 매핑된 값이 없으면 빈 목록이다. */
  public List<String> getAllowedValues() {
    return allowedValues == null ? List.of() : List.of(allowedValues);
  }

  /** 허용 값의 한국어 이름표 — 매핑된 값이 없으면 빈 목록이다. */
  public List<String> getAllowedLabelsKo() {
    return allowedLabelsKo == null ? List.of() : List.of(allowedLabelsKo);
  }
}
