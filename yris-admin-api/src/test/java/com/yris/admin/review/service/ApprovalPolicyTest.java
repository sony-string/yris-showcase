package com.yris.admin.review.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.yris.admin.review.service.ApprovalPolicy.ViewState;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/**
 * 자격 판정식 두 문턱 — 서버 안 사본 하나가 목록 자격과 승인 사전 판정을 함께 낸다.
 *
 * <p>여기서 고정하는 것은 조건의 <strong>순서</strong>이기도 하다. 화면이 첫 조건으로 문구를 고르므로 순서가 바뀌면 같은 뷰가 다른 안내를 받는다.
 */
class ApprovalPolicyTest {

  private static final ViewState CLEAN_VALIDATED = state("ko", "validated", false, false);
  private static final ViewState CLEAN_SOURCE = state("en", "validated", false, false);

  @Nested
  @DisplayName("승인 사전 판정")
  class ApprovalBlocker {

    @Test
    @DisplayName("검증 상태·무신호·무명령·원어 적격이면 통과한다")
    void passesCleanValidatedView() {
      assertThat(ApprovalPolicy.approvalBlocker(CLEAN_VALIDATED, 0, CLEAN_SOURCE)).isEmpty();
    }

    @Test
    @DisplayName("검증 상태가 아니면 status가 첫 조건이다")
    void blocksOnStatusFirst() {
      ViewState draft = state("ko", "draft", true, true);
      assertThat(ApprovalPolicy.approvalBlocker(draft, 3, null))
          .contains(ApprovalPolicy.CONDITION_STATUS);
    }

    @Test
    @DisplayName("검역 신호는 격리·명령보다 앞선 조건이다")
    void blocksOnQuarantineBeforeIsolation() {
      ViewState quarantined = state("ko", "validated", true, true);
      assertThat(ApprovalPolicy.approvalBlocker(quarantined, 3, null))
          .contains(ApprovalPolicy.CONDITION_QUARANTINE);
    }

    @Test
    @DisplayName("격리 신호는 명령보다 앞선 조건이다")
    void blocksOnIsolationBeforePendingCommands() {
      ViewState isolated = state("ko", "validated", false, true);
      assertThat(ApprovalPolicy.approvalBlocker(isolated, 3, CLEAN_SOURCE))
          .contains(ApprovalPolicy.CONDITION_ISOLATION);
    }

    @Test
    @DisplayName("미소화 명령이 있으면 pending-commands다")
    void blocksOnPendingCommands() {
      assertThat(ApprovalPolicy.approvalBlocker(CLEAN_VALIDATED, 1, CLEAN_SOURCE))
          .contains(ApprovalPolicy.CONDITION_PENDING_COMMANDS);
    }

    /** 계약이 번역 승인에 원어 형제를 동반 승인하므로, 형제가 승인 가능 계열이 아니면 전량이 되돌아온다 — 그 거절을 앞에서 가른다. */
    @Test
    @DisplayName("번역 행은 원어 형제가 적격이 아니면 source-not-approvable이다")
    void blocksTranslationWhenSourceIsNotApprovable() {
      assertThat(
              ApprovalPolicy.approvalBlocker(
                  CLEAN_VALIDATED, 0, state("en", "draft", false, false)))
          .contains(ApprovalPolicy.CONDITION_SOURCE_NOT_APPROVABLE);
      assertThat(ApprovalPolicy.approvalBlocker(CLEAN_VALIDATED, 0, null))
          .as("형제 부재도 같은 거절이다 — 계약이 행 부재를 동반 승인 불가로 던진다")
          .contains(ApprovalPolicy.CONDITION_SOURCE_NOT_APPROVABLE);
      assertThat(
              ApprovalPolicy.approvalBlocker(
                  CLEAN_VALIDATED, 0, state("en", "validated", true, false)))
          .as("검역 걸린 검증 상태는 승인 가능 계열이 아니다")
          .contains(ApprovalPolicy.CONDITION_SOURCE_NOT_APPROVABLE);
    }

    @Test
    @DisplayName("원어 형제가 이미 승인·게시면 통과한다")
    void passesWhenSourceAlreadyApprovedOrPublished() {
      assertThat(
              ApprovalPolicy.approvalBlocker(
                  CLEAN_VALIDATED, 0, state("en", "approved", false, false)))
          .isEmpty();
      assertThat(
              ApprovalPolicy.approvalBlocker(
                  CLEAN_VALIDATED, 0, state("en", "published", false, false)))
          .isEmpty();
    }

    @Test
    @DisplayName("원어 행은 형제 축을 보지 않는다")
    void skipsSourceAxisForSourceRows() {
      assertThat(ApprovalPolicy.approvalBlocker(CLEAN_SOURCE, 0, null)).isEmpty();
    }
  }

  @Nested
  @DisplayName("일괄 자격")
  class BatchApprovable {

    /** 확인 체크로 넘기는 신호는 단건 승인을 막지 않지만 일괄 자격에서는 빠진다. */
    @Test
    @DisplayName("확인 체크 신호만 켜진 검증 뷰는 단건은 통과하고 일괄은 아니다")
    void acknowledgeableSignalsBlockOnlyBatch() {
      ViewState harnessOnly =
          new ViewState("ko", "validated", false, true, false, false, false, false);
      assertThat(ApprovalPolicy.approvalBlocker(harnessOnly, 0, CLEAN_SOURCE)).isEmpty();
      assertThat(ApprovalPolicy.isBatchApprovable(harnessOnly, 0, CLEAN_SOURCE)).isFalse();
      assertThat(ApprovalPolicy.isBatchApprovable(CLEAN_VALIDATED, 0, CLEAN_SOURCE)).isTrue();
    }

    @Test
    @DisplayName("신호 수는 6종을 센다 — 자문·원어 축은 신호가 아니다")
    void countsSixSignals() {
      assertThat(new ViewState("ko", "draft", true, true, true, true, true, true).signalCount())
          .isEqualTo(6);
      assertThat(CLEAN_VALIDATED.signalCount()).isZero();
    }
  }

  @Nested
  @DisplayName("검역 해제·승인 취소")
  class ReleaseAndDemote {

    @Test
    @DisplayName("검역 해제는 초안 상태에 검역 신호가 있어야 한다")
    void releaseRequiresQuarantinedDraft() {
      assertThat(ApprovalPolicy.releaseBlocker(state("ko", "draft", true, false))).isEmpty();
      assertThat(ApprovalPolicy.releaseBlocker(state("ko", "validated", true, false)))
          .contains(ApprovalPolicy.CONDITION_STATUS);
      assertThat(ApprovalPolicy.releaseBlocker(state("ko", "draft", false, false)))
          .contains(ApprovalPolicy.CONDITION_QUARANTINE);
    }

    /** 게시 중은 조건을 따로 낸다 — 화면이 내림 안내를 이 조건으로 만든다. */
    @Test
    @DisplayName("승인 취소는 승인 상태만 되돌리고 게시 중은 published로 가른다")
    void demoteRequiresApproved() {
      assertThat(ApprovalPolicy.demoteBlocker(state("ko", "approved", false, false))).isEmpty();
      assertThat(ApprovalPolicy.demoteBlocker(state("ko", "published", false, false)))
          .contains(ApprovalPolicy.CONDITION_PUBLISHED);
      assertThat(ApprovalPolicy.demoteBlocker(state("ko", "validated", false, false)))
          .contains(ApprovalPolicy.CONDITION_STATUS);
    }
  }

  private static ViewState state(
      String lang, String status, boolean forwardBleed, boolean isolation) {
    return new ViewState(lang, status, forwardBleed, false, false, false, false, isolation);
  }
}
