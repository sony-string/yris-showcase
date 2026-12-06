package com.yris.admin.cowatchbot.service;

import java.util.UUID;

/**
 * core 내부 포트의 시스템 계정 첫 RT 발급을 부른다(SPEC-FDH-336-admin-be §3.5 · ARCH-FDH-336 §5 ②). 통합 테스트는 이 경계를
 * 목으로 갈아 끼운다.
 */
public interface CoreSystemTokenClient {

  /** {@code POST /v1/internal/system-accounts/{uid}/refresh-tokens}를 한 번 부른다. 다시 시도하지 않는다. */
  SystemTokenOutcome issue(UUID uid);
}
