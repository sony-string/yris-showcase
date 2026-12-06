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
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/**
 * {@code contract.v_review_card_target} — 검수 화면 카드 한 장의 <strong>값 교정 지목</strong>.
 *
 * <p>값 교정 명령은 대상을 접기 키나 게시본 안 경로로 지목하는데, 뷰 본문에는 그 식별자가 없다 — 본문의 필드 어휘를 프론트 렌더 계약이 잠그고 있어 어드민 내부
 * 식별자를 실을 자리가 없고, 실으면 사용자 게시본까지 딸려 나간다. 그래서 계약이 본문 밖에서 «이 카드는 어디를 고치면 되는가»를 낸다.
 *
 * <p>두 갈래의 축을 함께 매핑한다. 카드와 짝짓는 게시본 안 경로와 고칠 수 있는 필드 목록은 뷰 직접 교정이 쓰고, 근원 사실 축(접기 키·사실 안 경로·회차)은 원천
 * 사실 교정과 카드 삭제가 쓴다. 근원 축은 화면이 보내지 않는다 — 서버가 화면이 지목한 카드 경로로 이 행을 다시 읽어 채운다. 화면이 키를 옮겨 적게 두면 다른 카드의
 * 사실을 고치는 오기가 그대로 적재된다.
 *
 * <p>모수는 활성 판이라 뷰 4튜플에 카드 경로를 더한 다섯 값이 논리 키다({@link ReviewCardTargetViewId}). 뷰에는 유일 제약이 없으므로 그 가정을
 * {@code ContractViewMappingIT}가 실제 행으로 확인한다. {@code @Immutable}·{@code @Id} 규율의 근거는 {@link
 * OnboardingRegistrationView}에 있다.
 */
@Entity
@Immutable
@Table(name = "v_review_card_target", schema = "contract")
@IdClass(ReviewCardTargetViewId.class)
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class ReviewCardTargetView {

  @Id
  @Column(name = "anime_id")
  private Long animeId;

  @Id
  @Column(name = "boundary_n")
  private Integer boundaryN;

  @Id
  @Column(name = "lang")
  private String lang;

  @Id
  @Column(name = "block_type")
  private String blockType;

  /** 게시본 안 그 카드의 위치 — 화면이 렌더한 카드와 이 행을 짝짓고, 값 교정 명령에 그대로 되돌려 보내는 축이다. */
  @Id
  @Column(name = "view_path")
  private String viewPath;

  /** 그 카드를 낸 사실의 접기 키. 재개전 카드는 원 키 뒤에 접미가 붙는다. 비어 있으면 근원 지목이 불가한 카드다. */
  @Column(name = "fold_key")
  private String foldKey;

  /** 사실 본문 안 그 카드의 자리 — 게시본 안 경로와 다르다(병합이 여러 사실의 배열을 이어 붙인다). 빈 문자열이면 사실 최상위다. */
  @Column(name = "fact_path")
  private String factPath;

  /** 그 사실이 사는 회차 — 같은 키가 여러 회차에 있을 때 고칠 체인을 고른다. */
  @Column(name = "episode_ordinal")
  private Integer episodeOrdinal;

  /**
   * 그 카드가 지금 보여 주는 값을 낸 회차별 사실 — JSON 배열 문자열, 회차 오름차순. 원소 키는 계약 표기 그대로({@code fold_key}·{@code
   * episode_ordinal}·{@code fact_path}·{@code fields})다.
   *
   * <p>누적 블록의 카드는 처음 나온 회차 사실과 이후 회차 증분 사실을 합친 것이라, 원천을 고치려면 그중 어느 회차 사실인지 골라야 한다. 원소마다 접기 키가 따로 있다
   * — 같은 카드로 접힌 사실이 서로 다른 저장 키일 수 있다. 출처는 뷰 판과 따로 사는 곁표에서 카드 좌표가 전부 맞을 때만 붙고, 아직 채워지지 않았으면 비어 있다(다음
   * 잡이 채운다).
   */
  @JdbcTypeCode(SqlTypes.JSON)
  @Column(name = "sources")
  private String sources;

  /** 그 카드에서 실제로 고칠 수 있는 필드 이름. 빈 배열이면 필드가 전부 코드 소유라 여기서 고칠 수 없는 카드다. */
  @Column(name = "editable_fields")
  private String[] editableFields;

  /**
   * 고칠 수 있는 필드 목록.
   *
   * @return 매핑된 값이 없으면 빈 목록. 계약상 {@code NOT NULL}이라 빈 배열이 «고칠 수 없는 카드»다
   */
  public List<String> getEditableFields() {
    return editableFields == null ? List.of() : List.of(editableFields);
  }
}
