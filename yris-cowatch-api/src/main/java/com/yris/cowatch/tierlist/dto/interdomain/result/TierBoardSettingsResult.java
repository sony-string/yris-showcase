package com.yris.cowatch.tierlist.dto.interdomain.result;

/**
 * 저장한 비공개·잠금.
 *
 * @param isPrivate 목록에 주소를 내지 않는지
 * @param isLocked 주인까지 모두의 이동을 막았는지
 */
public record TierBoardSettingsResult(boolean isPrivate, boolean isLocked) {}
