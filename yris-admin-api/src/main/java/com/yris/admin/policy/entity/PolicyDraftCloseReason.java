package com.yris.admin.policy.entity;

/**
 * 작성본이 끝난 사유(SD-9). 저장 값은 enum 이름 그대로다 — {@code ck_policy_draft_close_reason}이 같은 두 값을 막는다.
 *
 * <p>시행으로 닫으면 본문을 비우고(같은 본문이 두 DB 에 남지 않는다), 삭제로 닫으면 본문을 남긴다.
 */
public enum PolicyDraftCloseReason {
  PUBLISHED,
  DELETED
}
