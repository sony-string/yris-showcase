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
 * {@code contract.v_subtitle_mapping} — 자막 파일이 어느 회차에 붙었는지.
 *
 * <p><strong>모수가 매핑 상태 전체다.</strong> 이미 붙은 매핑과 아직 회차를 확정하지 못한 파일이 한 표면에 함께 실리므로, 행 수를 세면 «처리할 일»이
 * 아니라 «자막 파일 수»가 나온다. 차단 배너가 세는 것은 그중 미해소 갈래뿐이고, 그 갈래를 가르는 축이 매핑 상태 하나다.
 *
 * <p><strong>컬럼을 전부 매핑하지 않는다.</strong> 파서 추정 후보는 매핑 확정 화면의 재료다. 이 표면의 소비자는 둘이다 — 개요 탭은 «미해소가 몇
 * 건인가»를(논리 키 넷 + 상태 축), 자막 매핑 탭은 «어느 회차에 무엇이 어떻게 붙었나»를(회차·유래·주소 축) 묻는다.
 *
 * <p>{@code @Immutable}·{@code @Id} 규율의 근거는 {@link OnboardingRegistrationView}에 있다. 이 뷰는 단일 유일 컬럼을
 * 주지 않아 복합키를 쓴다 — 두 갈래를 이어 붙인 표면이라 유일성이 계약의 약속일 뿐이고, 그 약속을 실제 DB로 확인하는 것이 매핑 통합 테스트다.
 */
@Entity
@Immutable
@Table(name = "v_subtitle_mapping", schema = "contract")
@IdClass(SubtitleMappingViewId.class)
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class SubtitleMappingView {

  @Id
  @Column(name = "anime_id")
  private Long animeId;

  /** 자막 소스 어댑터 이름. */
  @Id
  @Column(name = "source")
  private String source;

  /** 자막 소스의 엔트리(시즌 단위 폴더) — 확정 명령이 대상을 지목할 때 쓰는 성분이다. */
  @Id
  @Column(name = "entry")
  private String entry;

  /** 자막 파일명. 엔트리와 함께 파일 하나를 특정한다. */
  @Id
  @Column(name = "file")
  private String file;

  /**
   * 매핑 갈래 — 붙었는가, 아직 못 붙였는가.
   *
   * <p>«처리해야 할 일»이라는 뜻은 미해소 갈래에만 붙는다. 닫힌 열거로 역직렬화하지 않는 이유는 다른 계약 어휘와 같다 — 세는 조건이 «그 값인가»라 나머지 값을 알
   * 필요가 없다.
   */
  @Column(name = "mapping_state", nullable = false)
  private String mappingState;

  /** 붙은 통산 회차. {@code null} = 아직 회차를 확정하지 못한 파일(확정 대기) — 회차 축 조립의 모수 밖이다. */
  @Column(name = "episode_ordinal")
  private Integer episodeOrdinal;

  /**
   * 매핑의 유래 — {@code auto}(파이프라인)·{@code manual}(사람). 확정 대기 행은 {@code null}이다.
   *
   * <p>닫힌 열거로 역직렬화하지 않는 이유는 다른 계약 어휘와 같다 — 판정 조건이 «manual인가» 하나라 나머지 값을 알 필요가 없다.
   */
  @Column(name = "correction_channel")
  private String correctionChannel;

  /** 엔트리(시즌 폴더) 링크. 대응이 영속되지 않은 엔트리는 {@code null}이다. */
  @Column(name = "entry_url")
  private String entryUrl;

  /** 사람이 직접 매단 파일 주소. 자동 매핑 행은 계약상 {@code null} 고정이다. */
  @Column(name = "file_url")
  private String fileUrl;
}
