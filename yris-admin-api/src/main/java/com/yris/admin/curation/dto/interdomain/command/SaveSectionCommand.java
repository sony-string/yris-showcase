package com.yris.admin.curation.dto.interdomain.command;

import com.yris.admin.curation.dto.interdomain.command.CreateSectionCommand.ItemInput;
import java.util.List;

/**
 * 섹션 저장 — 요청이 곧 그 섹션의 전체 상태다(단층 편집). 필드 전부 검증 전 원문이다.
 *
 * @param sectionId 대상 섹션
 * @param slug 조회·캐시 키 — 게시 중 변경은 거절된다
 * @param titleKo 제목 한국어 — 계약상 필수
 * @param titleEn 제목 영문 — 선택
 * @param subtitleKo 부제 한국어 — 선택
 * @param subtitleEn 부제 영문 — 선택
 * @param items 작품 구성 전량 — 여기 없는 기존 항목은 물리 삭제된다
 * @param actorName 저장자 — 세션에서 온다
 */
public record SaveSectionCommand(
    Long sectionId,
    String slug,
    String titleKo,
    String titleEn,
    String subtitleKo,
    String subtitleEn,
    List<ItemInput> items,
    String actorName) {

  public SaveSectionCommand {
    items = items == null ? List.of() : List.copyOf(items);
  }
}
