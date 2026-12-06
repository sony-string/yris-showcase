package com.yris.admin.crossdb.guidegen.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.Immutable;

/**
 * {@code contract.v_source_mapping} — 회차 제목 소스의 항목이 우리 회차 축에 붙었는지.
 *
 * <p><strong>모수가 매핑 상태 전체다.</strong> 붙은 항목과 아직 못 붙은 항목이 한 표면에 함께 실린다 — 그래서 행 수는 «처리할 일»이 아니라 «소스가 준
 * 항목 수»이고, 미해소는 {@link #mappingState}가 {@link
 * com.yris.admin.crossdb.guidegen.repository.ContractViewSql#SOURCE_MAPPING_REVIEW_REQUIRED}인 행만이다.
 * 자막 축({@link SubtitleMappingView})이 같은 어휘를 쓰는 것은 두 표면을 나란히 읽는 화면이 갈래를 축마다 다른 말로 읽지 않게 하려는 것이다.
 *
 * <p><strong>이 표면은 컬럼을 거의 다 든다.</strong> 자막 축과 달리 건수만 세고 끝나지 않는다 — 어드민이 소스 사이트를 열지 않고 회차를 지목해야 하므로
 * 실패 당시의 제목·방영일 스냅샷과 실패 갈래가 화면까지 그대로 나간다.
 *
 * <p>{@link #marker}·{@link #mappingState}·{@link #correctionChannel}을 닫힌 열거로 받지 않는다. 계약에 갈래가 하나
 * 늘어도 목록이 무너지지 않아야 하고, 사람이 읽는 문구로 옮기는 것은 화면 몫이다.
 *
 * <p>{@code @Immutable}·{@code @Id} 규율의 근거는 {@link OnboardingRegistrationView}에 있다.
 */
@Entity
@Immutable
@Table(name = "v_source_mapping", schema = "contract")
@IdClass(SourceMappingViewId.class)
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class SourceMappingView {

  @Id
  @Column(name = "anime_id")
  private Long animeId;

  /** 회차 제목을 가져온 소스 어댑터 이름. 자막 소스는 이 표면의 모수에서 빠진다. */
  @Id
  @Column(name = "source")
  private String source;

  /** 소스측 항목 식별자 — 한 값이다. 확정 명령의 대상 키 성분이기도 하다. */
  @Id
  @Column(name = "source_key")
  private String sourceKey;

  /** 이 항목이 결합된 통산 회차. {@code null}이면 아직 어느 회차에도 붙지 않았다는 뜻이다. */
  @Column(name = "episode_ordinal")
  private Integer episodeOrdinal;

  /** 매핑 갈래 — 붙었는가, 아직 못 붙였는가. */
  @Column(name = "mapping_state", nullable = false)
  private String mappingState;

  /** 누가 붙였는지. 아직 못 붙은 행은 아무도 붙이지 않았으므로 {@code null}이다. */
  @Column(name = "correction_channel")
  private String correctionChannel;

  /** 매핑 실패 갈래 코드 — 해소되면 사라진다. 사람 말로 옮기는 것은 화면이 한다. */
  @Column(name = "marker")
  private String marker;

  /** 소스가 보여 준 원어 제목 스냅샷. <strong>회차 제목의 정본이 아니다</strong> — 정본은 작품 메타 표면이다. */
  @Column(name = "source_title_en")
  private String sourceTitleEn;

  /** 소스가 보여 준 한국어 제목 스냅샷. 정본이 아닌 것은 원어 축과 같다. */
  @Column(name = "source_title_ko")
  private String sourceTitleKo;

  /**
   * 소스가 보여 준 방영일 표기.
   *
   * <p>문자열인 것은 계약이 그렇기 때문이다 — 연도만 든 값·빈 값도 그대로 들어오므로 날짜로 캐스팅하면 실패분을 보여 주는 것이 목적인 값이 형식 때문에 실패분을
   * 삼킨다.
   */
  @Column(name = "source_air_date")
  private String sourceAirDate;
}
