package com.yris.admin.curation.dto.interdomain.command;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * 게시 구성 일괄 반영 — 이 목록이 게시 전량이고 배열 순서가 곧 게시 순서다. 검증 전 원문이다.
 *
 * <p>방어 복사가 {@code List.copyOf}가 아닌 것은 null 원소 때문이다 — 검증 전 원문이라 {@code [1, null]} 같은 본문도 여기서는 살아서
 * 검증기까지 가야 계약 슬러그(400)로 거절된다. {@code List.copyOf}는 그 원소에서 즉시 NPE를 던져 500으로 샌다.
 *
 * @param sectionIds 게시할 섹션 식별자 — 빈 배열은 전량 비우기
 * @param actorName 반영자 — 세션에서 오고, 반영 이력의 행위자로 굳는다
 */
public record ApplyPublishedSetCommand(List<Long> sectionIds, String actorName) {

  public ApplyPublishedSetCommand {
    sectionIds =
        sectionIds == null ? null : Collections.unmodifiableList(new ArrayList<>(sectionIds));
  }
}
