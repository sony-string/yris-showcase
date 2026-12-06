package com.yris.admin.review.service;

import com.yris.admin.crossdb.guidegen.repository.ContractFunctionSql;
import com.yris.admin.crossdb.guidegen.repository.ReviewQueueViewRepository.ReviewStateRow;
import java.util.Optional;
import java.util.Set;

/**
 * 승인 자격 판정식 — <strong>서버 안 사본 하나</strong>로 두 문턱을 낸다.
 *
 * <p>목록 행의 «확인 체크 없이 묶어 올릴 수 있는가»와 전이 직전의 «승인해도 되는가»가 같은 규칙에서 나와야 한다. 규칙이 화면과 서버에 두 벌로 갈리면 계약이 바뀔 때
 * 한쪽만 고쳐지고, 그 어긋남은 «화면은 된다는데 서버가 막는다»로만 드러난다. 최종 권위는 계약 함수이고 이것은 그 앞의 선차단이다.
 *
 * <p>두 문턱이 다른 자리는 <strong>확인 체크로 넘기는 신호 4종</strong>(하네스·자동 보강·임시 이름·가림 대체)이다. 단건 승인은 화면이 체크를 요구하고
 * 서버는 막지 않으므로 사전 판정에 들지 않지만, 일괄 자격은 신호 6종이 전부 꺼진 행만 인정한다. 사람 해소가 필수인 두 신호(검역·격리)는 양쪽 다 막는다.
 *
 * <p><strong>원어 형제 축</strong>: 번역 행의 승인은 계약이 원어(EN) 형제를 동반 승인하므로, 형제가 승인 가능 계열(검역 없는 검증 상태·승인·게시)이
 * 아니면 계약이 전량을 되돌린다. 그 거절을 함수 예외로 받기 전에 여기서 가른다 — 형제가 없는 것도 같은 거절이다.
 */
public final class ApprovalPolicy {

  /** 조건 슬러그 — 상태가 자격 상태가 아니다. */
  public static final String CONDITION_STATUS = "status";

  /** 조건 슬러그 — 전방 누출 검역 신호가 걸려 있다(사람 해소 필수). 검역 해제에서는 «검역이 없다»도 이 조건이다. */
  public static final String CONDITION_QUARANTINE = "quarantine";

  /** 조건 슬러그 — 격리 신호가 걸려 있다(재생성으로 해소). */
  public static final String CONDITION_ISOLATION = "isolation";

  /** 조건 슬러그 — 아직 소화되지 않은 명령이 있다. */
  public static final String CONDITION_PENDING_COMMANDS = "pending-commands";

  /** 조건 슬러그 — 원어(EN) 형제가 승인 가능 계열이 아니다. */
  public static final String CONDITION_SOURCE_NOT_APPROVABLE = "source-not-approvable";

  /** 조건 슬러그 — 게시본이 이미 나가 승인 취소로 되돌릴 수 없다(내림 갈래로 간다). */
  public static final String CONDITION_PUBLISHED = "published";

  /** 조건 슬러그 — 검역 해제가 계약에서 0행으로 끝났고 서버는 게이트 열을 볼 수 없어 사유를 가리지 못한다. */
  public static final String CONDITION_GATE_UNKNOWN = "gate-unknown";

  /** 원어 언어 — 번역 행의 승인이 동반 승인할 형제의 언어다. */
  public static final String SOURCE_LANG = "en";

  /** 원어 형제가 승인 가능 계열로 인정되는 상태 — 검증 상태는 검역이 없을 때만이다. */
  private static final Set<String> SOURCE_APPROVED_STATUSES =
      Set.of(ContractFunctionSql.STATUS_APPROVED, ContractFunctionSql.STATUS_PUBLISHED);

  private ApprovalPolicy() {}

  /**
   * 승인 사전 판정 — 걸린 첫 조건 하나.
   *
   * <p>조건 순서가 곧 응답이다: 상태 → 검역 → 격리 → 미소화 명령 → 원어 형제. 화면은 첫 조건으로 문구를 고르므로 순서를 바꾸면 같은 뷰가 다른 안내를 받는다.
   *
   * @param view 대상 뷰의 상태 축
   * @param pendingCommands 그 뷰를 대상으로 아직 소화되지 않은 명령 수
   * @param source 같은 4튜플 원어 형제의 상태 축. 대상이 원어 행이면 보지 않고, 번역 행인데 {@code null}이면 형제 부재다
   * @return 걸린 조건 슬러그. 전부 통과하면 비어 있다
   */
  public static Optional<String> approvalBlocker(
      ViewState view, long pendingCommands, ViewState source) {
    if (!ContractFunctionSql.STATUS_VALIDATED.equals(view.status())) {
      return Optional.of(CONDITION_STATUS);
    }
    if (view.forwardBleed()) {
      return Optional.of(CONDITION_QUARANTINE);
    }
    if (view.isolation()) {
      return Optional.of(CONDITION_ISOLATION);
    }
    if (pendingCommands > 0) {
      return Optional.of(CONDITION_PENDING_COMMANDS);
    }
    if (!SOURCE_LANG.equals(view.lang()) && !isSourceApprovable(source)) {
      return Optional.of(CONDITION_SOURCE_NOT_APPROVABLE);
    }
    return Optional.empty();
  }

  /** 일괄 자격 — 승인 사전 판정 통과에 더해 신호 6종이 전부 꺼져 있어야 한다. */
  public static boolean isBatchApprovable(ViewState view, long pendingCommands, ViewState source) {
    return approvalBlocker(view, pendingCommands, source).isEmpty() && view.signalCount() == 0;
  }

  /**
   * 검역 해제 사전 판정 — 초안 상태에 검역 신호가 있어야 한다.
   *
   * <p>게이트 통과 재확인은 계약 함수 몫이다. 계약 뷰에 게이트 열이 없어 서버가 미리 볼 수 없다.
   */
  public static Optional<String> releaseBlocker(ViewState view) {
    if (!ContractFunctionSql.STATUS_DRAFT.equals(view.status())) {
      return Optional.of(CONDITION_STATUS);
    }
    if (!view.forwardBleed()) {
      return Optional.of(CONDITION_QUARANTINE);
    }
    return Optional.empty();
  }

  /**
   * 승인 취소 사전 판정 — 승인 상태만 되돌린다.
   *
   * <p>게시 중은 조건을 따로 낸다. 계약에 게시 중에서 초안으로 가는 통로가 없어 그 조작은 내림 갈래로 가야 하고, 화면이 그 안내를 이 조건으로 만든다.
   */
  public static Optional<String> demoteBlocker(ViewState view) {
    if (ContractFunctionSql.STATUS_PUBLISHED.equals(view.status())) {
      return Optional.of(CONDITION_PUBLISHED);
    }
    if (!ContractFunctionSql.STATUS_APPROVED.equals(view.status())) {
      return Optional.of(CONDITION_STATUS);
    }
    return Optional.empty();
  }

  /** 원어 형제가 승인 가능 계열인가 — 검역 없는 검증 상태이거나 이미 승인·게시된 판. 형제가 없으면 아니다. */
  public static boolean isSourceApprovable(ViewState source) {
    if (source == null) {
      return false;
    }
    if (ContractFunctionSql.STATUS_VALIDATED.equals(source.status())) {
      return !source.forwardBleed();
    }
    return SOURCE_APPROVED_STATUSES.contains(source.status());
  }

  /**
   * 판정에 필요한 뷰의 상태 축 — 언어·상태·위험 신호 6종.
   *
   * @param lang 뷰 언어
   * @param status 뷰 상태
   * @param forwardBleed 전방 누출 검역 신호
   * @param harness 하네스 신호
   * @param enrichedAuto 자동 보강 신호
   * @param nameAuto 임시 이름 신호
   * @param maskingFallback 가림 대체 신호
   * @param isolation 격리 신호
   */
  public record ViewState(
      String lang,
      String status,
      boolean forwardBleed,
      boolean harness,
      boolean enrichedAuto,
      boolean nameAuto,
      boolean maskingFallback,
      boolean isolation) {

    /** 계약 뷰의 상태 프로젝션에서 옮긴다. */
    public static ViewState of(ReviewStateRow row) {
      return new ViewState(
          row.getLang(),
          row.getStatus(),
          row.getSignalForwardBleed(),
          row.getSignalHarness(),
          row.getSignalEnrichedAuto(),
          row.getSignalNameAuto(),
          row.getSignalMaskingFallback(),
          row.getSignalIsolation());
    }

    /** 켜진 위험 신호 수 — 탭 배지 값이자 일괄 자격의 둘째 문턱이다. 자문·원어 축은 신호가 아니라 세지 않는다. */
    public int signalCount() {
      int count = 0;
      for (boolean signal :
          new boolean[] {
            forwardBleed, harness, enrichedAuto, nameAuto, maskingFallback, isolation
          }) {
        if (signal) {
          count++;
        }
      }
      return count;
    }
  }
}
