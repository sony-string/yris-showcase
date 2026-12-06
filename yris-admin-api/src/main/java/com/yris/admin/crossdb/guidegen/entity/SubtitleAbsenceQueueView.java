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
 * {@code contract.v_subtitle_absence_queue} — 「이 회차엔 자막이 정말 없다」는 확인을 기다리는 회차.
 *
 * <p><strong>모수가 이미 미확정분뿐이다.</strong> 어드민이 부재를 확정한 회차는 이 표면에서 빠지므로, 차단 배너가 셀 것은 조건 없이 그 작품의 행 수다 —
 * 확정 여부 열을 필터 축으로 쓰지 않는다(계약이 그 값을 항상 거짓으로 고정해 두었고, 다른 큐와 행 형태를 맞추려고 실을 뿐이다).
 *
 * <p>같은 자막 축이지만 {@link SubtitleMappingView}와 묻는 것이 다르다. 저쪽은 파일 단위로 «이 파일이 몇 화인가»를, 이쪽은 회차 단위로 «이
 * 회차엔 정말 파일이 없는가»를 묻고, 확인 결과가 서로 다른 명령으로 간다. 소비자는 둘이다 — 개요 탭은 행 수만 세고, 자막 매핑 탭은 부재 의심 행의 후보 파일 수·판단
 * 사유·소스 엔트리 링크까지 그린다.
 *
 * <p>{@code @Immutable}·{@code @Id} 규율의 근거는 {@link OnboardingRegistrationView}에 있다.
 */
@Entity
@Immutable
@Table(name = "v_subtitle_absence_queue", schema = "contract")
@IdClass(SubtitleAbsenceQueueViewId.class)
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class SubtitleAbsenceQueueView {

  @Id
  @Column(name = "anime_id")
  private Long animeId;

  /** 자막 소스 어댑터 이름. */
  @Id
  @Column(name = "source")
  private String source;

  /** 자막이 없는 것으로 의심되는 통산 회차 번호. */
  @Id
  @Column(name = "episode_ordinal")
  private Integer episodeOrdinal;

  /**
   * 부재 확정 여부 — 이 표면에서는 항상 거짓이다.
   *
   * <p>거르는 데 쓰지 않으면서도 매핑하는 것은, 그 «항상 거짓»이 <strong>모수가 미확정분뿐</strong>이라는 계약의 표현이기 때문이다. 조건 없이 세는 이
   * 슬라이스의 판단이 그 사실 위에 서 있으므로, 사실이 바뀌면 매핑 통합 테스트가 먼저 빨개져야 한다.
   */
  @Column(name = "is_confirmed", nullable = false)
  private boolean confirmed;

  /** 그 회차를 주장하는 미확정 파일 수 — 0보다 크면 매핑 큐에 후보가 함께 올라 있다. */
  @Column(name = "candidate_count", nullable = false)
  private int candidateCount;

  /** 왜 부재 의심으로 올라왔는지의 단서. 계약이 빈 문자열을 줄 수 있고 그대로 나른다 — 표기 판단은 화면 몫이다. */
  @Column(name = "marker", nullable = false)
  private String marker;

  /** 그 회차를 확인하려면 열어야 할 소스 엔트리. 빈 문자열 = 특정 불가(정상 상태). */
  @Column(name = "source_entry", nullable = false)
  private String sourceEntry;

  /** 소스 엔트리의 링크. 빈 문자열 = 대응 미영속·엔트리 미특정(정상 상태 — 계약 §3.6). */
  @Column(name = "source_entry_url", nullable = false)
  private String sourceEntryUrl;
}
