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
 * {@code contract.v_review_queue} — 물질화된 뷰의 <strong>활성 판</strong> 한 줄.
 *
 * <p><strong>이름이 «큐»지만 대기 목록이 아니다.</strong> 이 표면은 상태를 가리지 않고 활성 판 전량을 싣는다 — 검수 대기분만 보려면 상태로 걸러야 한다.
 * 대시보드가 세는 검수 대기 수는 그 걸러진 부분집합, 즉 사람 승인 판정을 아직 거치지 않은 두 상태({@code draft}·{@code validated})의 행 수다.
 * 승인·게시·숨김까지 세면 이미 끝난 일이 대기 수치로 남는다.
 *
 * <p><strong>컬럼을 전부 매핑하지는 않는다.</strong> 대시보드가 묻는 것은 «어느 작품의 몇 건이 아직 검수 전인가»이고, 작품 게시(FDH-183)가 묻는
 * 것은 «이 경계에 무엇이 서 있고 무엇이 위험 신호를 달고 있는가»다 — 두 질문이 필요로 하는 만큼만 든다. 게시본 본문·마스킹 실측·하네스 판정은 검수
 * 화면(FDH-138)의 재료이고, 미리 매핑하면 그 계약이 바뀔 때 이 두 화면이 함께 깨진다.
 *
 * <p>{@code @Immutable}·{@code @Id} 규율의 근거는 {@link OnboardingRegistrationView}에 있다 — 같은 이유로 같은 규율이
 * 적용된다. 다만 유일성 가정의 모양이 다르다: 이 뷰는 활성 판 포인터를 통과해 만들어지므로 <strong>같은 네 값에 판이 여럿 쌓여도 실리는 행은
 * 하나</strong>여야 하고, 그 사실을 {@code ContractViewMappingIT}가 실제 DB로 확인한다.
 */
@Entity
@Immutable
@Table(name = "v_review_queue", schema = "contract")
@IdClass(ReviewQueueViewId.class)
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class ReviewQueueView {

  @Id
  @Column(name = "anime_id")
  private Long animeId;

  /** 스포일러 경계 회차 — 이 회차까지 본 사람에게 안전한 내용만 담긴 누적 뷰라는 뜻이다. */
  @Id
  @Column(name = "boundary_n")
  private Integer boundaryN;

  /** 뷰 언어. 지원 언어 둘을 모두 센다 — 언어마다 검수가 따로 걸리므로 한쪽만 세면 대기량이 절반으로 보인다. */
  @Id
  @Column(name = "lang")
  private String lang;

  @Id
  @Column(name = "block_type")
  private String blockType;

  /**
   * 뷰 상태 — 계약이 정한 다섯 값 중 하나가 문자열로 온다.
   *
   * <p>닫힌 enum으로 역직렬화하지 않는다. 어휘의 소유자는 파이프라인이고, 값이 하나 늘어나는 순간 어드민이 <strong>정상 데이터를 읽다가 터지는</strong>
   * 쪽으로 실패한다 — 세는 조건은 «둘 중 하나인가»라 나머지 값을 알 필요가 없다.
   */
  @Column(name = "status", nullable = false)
  private String status;

  /** 전방 누출 신호 — 경계 이후 내용이 샜을 가능성. */
  @Column(name = "signal_forward_bleed", nullable = false)
  private boolean signalForwardBleed;

  /** 하네스 신호 — 자동 품질 검사가 지적을 남겼다. */
  @Column(name = "signal_harness", nullable = false)
  private boolean signalHarness;

  /** 보강 자동 채택 신호 — 사람 확인 없이 보강분이 들어갔다. */
  @Column(name = "signal_enriched_auto", nullable = false)
  private boolean signalEnrichedAuto;

  /** 표기 자동 결정 신호 — 이름 표기를 사람이 고르지 않았다. */
  @Column(name = "signal_name_auto", nullable = false)
  private boolean signalNameAuto;

  /** 마스킹 폴백 신호 — 가려야 할 것을 규칙이 아니라 폴백으로 가렸다. */
  @Column(name = "signal_masking_fallback", nullable = false)
  private boolean signalMaskingFallback;

  /**
   * 격리 신호 — <strong>다른 다섯과 성격이 다르다</strong>.
   *
   * <p>나머지는 «봐 두라»는 표시지만 이것은 «이 뷰는 나갈 수 없다»는 판정이다. 그래서 게시 표의 신호 셈에서 빠지고(격리는 셈이 아니라 배제다), 대신 표·업로드
   * 목록 양쪽에서 그 행 자체를 뺀 뒤 «몇 건이 왜 빠졌는지»를 따로 안내한다(FR-5).
   */
  @Column(name = "signal_isolation", nullable = false)
  private boolean signalIsolation;

  /**
   * 격리 사유 코드 — 격리된 행에만 실린다.
   *
   * <p>닫힌 열거로 받지 않는 이유는 {@link #status}와 같다. 사유가 없는 격리 행도 있을 수 있어({@code view_review_reason}에 그 판의
   * 행이 없는 경우) 안내 목록을 만들 때 {@code null}을 걸러야 한다.
   */
  @Column(name = "isolation_reason_code")
  private String isolationReasonCode;

  /**
   * 지금 <strong>유효한</strong> 판 번호 — 게시된 판이 아니다.
   *
   * <p>게시 표의 「현재 게시본」 칸을 이 값으로 채우지 않는다(ARCH-FDH-146 §6 D-2). 「지금 무엇이 나가 있나」는 판 축({@code
   * version_published_at})의 질문이라 활성 판 번호로 대신할 수 없다 — 승인만 하고 아직 안 올린 새 판이 있으면 두 값이 갈린다.
   *
   * <p>이 칸이 쓰이는 자리는 하나다: 업로드 대상 목록이 «어느 판을 올리는가»를 함께 싣는 것.
   */
  @Column(name = "version", nullable = false)
  private Integer version;
}
