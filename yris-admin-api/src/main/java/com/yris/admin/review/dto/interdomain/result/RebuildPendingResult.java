package com.yris.admin.review.dto.interdomain.result;

import java.time.Instant;

/**
 * 다음 증분 잡에서 다시 만들어질 뷰 수 — 상태 넷은 합이 전체이고, 사람 수정본은 겹쳐 센다.
 *
 * @param total 전체
 * @param approved 승인
 * @param published 게시 중
 * @param hidden 숨김
 * @param other 그 밖(초안·검증·기록 뷰가 사라진 행)
 * @param adminEdited 사람이 직접 고친 판 — 상태와 겹친다
 * @param latestRecordedAt 가장 최근 기록 시각. 전체가 0이면 {@code null}
 */
public record RebuildPendingResult(
    long total,
    long approved,
    long published,
    long hidden,
    long other,
    long adminEdited,
    Instant latestRecordedAt) {}
