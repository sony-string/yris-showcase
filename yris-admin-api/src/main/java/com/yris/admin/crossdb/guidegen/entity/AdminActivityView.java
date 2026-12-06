package com.yris.admin.crossdb.guidegen.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.Immutable;

/**
 * {@code contract.v_admin_activity} — 어드민이 적재한 명령 1건의 생애.
 *
 * <p>모수는 명령 전량이라 대기 큐가 아니다 — 미소화·소화 완료·취소분이 모두 실린다. 그래서 미소화 카드는 산출 상태로 좁혀 읽고, 명령 취소는 그 상태로 «지금 취소할
 * 수 있는 명령인가»를 판정한다.
 *
 * <p><strong>컬럼 18종을 전부 매핑한다.</strong> 처음에는 개요·글로서리 탭이 묻는 대상 키와 후 값까지만 들었는데, 활동 기록 탭(FDH-210)이 전
 * 값·수리 지침·사유·적재자·소화 시각·취소 3열을 재료로 쓰면서 나머지를 더했고, 등장인물 탭(FDH-368)이 반영 대기 결정에 소화 실패를 싣느라 끝의 두 열을 더했다.
 * 기존 조회는 컬럼이 늘어도 영향받지 않는다 — 읽는 열만 읽는다.
 *
 * <p>{@code @Immutable}·{@code @Id} 규율의 근거는 {@link OnboardingRegistrationView}에 있다 — 명령 한 건이 곧 한
 * 행이라 식별자가 좁힘 없이 유일하다.
 */
@Entity
@Immutable
@Table(name = "v_admin_activity", schema = "contract")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class AdminActivityView {

  /** 화면이 갈래를 값 하나로 읽도록 계약이 접어 둔 산출 상태 — 아직 아무 일도 일어나지 않은 명령. */
  public static final String STATE_OPEN = "open";

  /** 파이프라인이 이미 집어 간 명령. 이 상태에서는 취소가 닫힌다. */
  public static final String STATE_FULFILLED = "fulfilled";

  /**
   * 이미 회수된 명령 — 행은 남고 취소자·시각만 붙은 상태다.
   *
   * <p>「회수할 것이 없다」의 두 갈래를 이름으로 가르려면 이 값이 필요하다: 소화분은 늦었다는 사실을 알려야 하고(409), 취소분은 <strong>이미 참인
   * 사실</strong>이라 조용히 성공해야 한다(200). 상태를 읽지 않고 「{@code open}이 아니다」로 뭉치면 그 둘이 같은 답을 받는다.
   */
  public static final String STATE_CANCELED = "canceled";

  @Id
  @Column(name = "command_id")
  private UUID commandId;

  @Column(name = "anime_id", nullable = false)
  private Long animeId;

  /**
   * 명령 유형 — 계약이 값을 늘릴 수 있어 문자열로 다룬다.
   *
   * <p>닫힌 열거로 역직렬화하면 계약이 유형 하나를 더하는 순간 어드민이 <strong>정상 데이터를 읽다가 터진다</strong>. 이 카드가 유형에 대해 하는 일은 대상
   * 라벨을 고르는 것뿐이고, 모르는 유형에는 폴백 라벨이 있다.
   */
  @Column(name = "command_type", nullable = false)
  private String commandType;

  /**
   * 명령 대상 키의 <strong>원문</strong> — 담기는 키 구성이 유형마다 다르다.
   *
   * <p>{@code jsonb}를 문자열로 든다({@link OnboardingRegistrationView}의 목록 축과 같은 이유다 — 읽기 전용이라 그것으로
   * 충분하다). 해석은 라벨을 조립하는 쪽이 한다.
   */
  @Column(name = "target_key", nullable = false)
  private String targetKey;

  /**
   * 명령이 소화되면 반영될 <strong>후 값</strong>의 원문 — 담기는 키 구성이 유형마다 다르다.
   *
   * <p>{@link #targetKey}와 같은 이유로 {@code jsonb}를 문자열로 든다. 해석은 유형을 아는 쪽이 한다 — 표기 교정에서는 {@code
   * display_ko} 한 칸이 어드민이 적재해 둔 교정값이고, 그 값을 등재 행에 접어 넣어야 어드민이 「무엇으로 고쳐 뒀는지」를 보고 명령을 두 번 쌓지 않는다.
   *
   * <p>교정값을 갖지 않는 명령 유형이 있어 {@code null}이 정상값이다.
   */
  @Column(name = "correction")
  private String correction;

  /**
   * 적재 시점의 <strong>전 값</strong> 스냅샷 원문 — 감사 전용이라 소화 입력이 아니다.
   *
   * <p>고칠 대상 행이 실재하는 유형에서만 채워지고 재생성형·내림·부재 확정·델타 교정에서는 {@code null}이 정상값이다. 후 값과 같은 이유로 {@code
   * jsonb}를 문자열로 든다.
   */
  @Column(name = "prior")
  private String prior;

  /** 재생성형 명령의 수리 지침. 값이 설 수 있는 유형은 블록 재생성·재번역뿐이고 나머지는 {@code null}이다. */
  @Column(name = "instruction")
  private String instruction;

  /** 적재 사유 — 자유 서식·감사 전용. 화면에 사유 입력이 없는 명령에서는 {@code null}이다. */
  @Column(name = "reason")
  private String reason;

  /** 이 명령을 적재한 어드민 이름. 계약이 빈 문자열을 막는다 — 활동 기록의 어드민 필터 축이다. */
  @Column(name = "actor_name", nullable = false)
  private String actorName;

  /** 명령이 적재된 시각 — 미소화 카드를 시간 역순으로 세우는 축이다. */
  @Column(name = "created_at", nullable = false)
  private Instant createdAt;

  /** 파이프라인이 이 명령을 소화했는가. 소화 마킹은 후속 잡이 찍는다. */
  @Column(name = "fulfilled", nullable = false)
  private boolean fulfilled;

  /** 소화 마킹 시각. 비어 있으면 아직 소화되지 않았다. */
  @Column(name = "fulfilled_at")
  private Instant fulfilledAt;

  /** 취소 시각. 비어 있으면 취소되지 않은 명령이다. */
  @Column(name = "canceled_at")
  private Instant canceledAt;

  /** 취소한 어드민 이름. 취소 시각과 항상 함께 서거나 함께 빈다. */
  @Column(name = "canceled_by")
  private String canceledBy;

  /** 취소 사유 — 자유 서식·감사 전용. */
  @Column(name = "cancel_reason")
  private String cancelReason;

  /**
   * 산출 상태 — {@link #STATE_OPEN}·{@link #STATE_FULFILLED}·취소됨 셋 중 하나가 문자열로 온다.
   *
   * <p><strong>소화와 취소는 서로 다른 축이다.</strong> 계약에는 열도 따로 서 있고 이 값은 그 둘을 하나로 접은 것이며, 취소가 먼저 판정된다. 이미
   * 소화된 명령은 취소 대상이 아니다 — 그것을 물리는 일은 취소가 아니라 반대 방향 명령을 새로 적재하는 일이다.
   */
  @Column(name = "activity_state", nullable = false)
  private String activityState;

  /**
   * 마지막 소화 실패의 종류 — 실패한 적 없거나 실패 뒤 소화에 성공했으면 {@code null}이다.
   *
   * <p>소화가 거절된 명령은 대기로 남는다. 이 값이 서 있으면 그 명령은 다음 잡에서도 같은 이유로 막힐 공산이 커서, 화면은 «소화 실패 — 취소 필요»를 그린다.
   */
  @Column(name = "last_digest_failure")
  private String lastDigestFailure;

  /** 그 실패 시각. */
  @Column(name = "last_digest_failed_at")
  private Instant lastDigestFailedAt;
}
