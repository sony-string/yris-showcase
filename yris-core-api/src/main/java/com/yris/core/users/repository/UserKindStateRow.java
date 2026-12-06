package com.yris.core.users.repository;

import com.yris.core.common.UserKind;
import java.time.Instant;

/**
 * 계정의 종류와 지움 시각 — 시스템 계정 첫 RT를 거절한 <b>사유를 로그에 남길 때만</b> 읽는다(SPEC-FDH-336-core-be §3.3).
 *
 * <p>발급 판정에는 쓰지 않는다. 판정은 활성 시스템 계정이 있는지 하나다.
 */
public record UserKindStateRow(UserKind kind, Instant deletedAt) {}
