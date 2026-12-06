package com.yris.admin.audit.dto.interdomain.command;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 감사 이벤트 한 줄의 재료.
 *
 * <p>행위자는 호출 도메인이 세션에서 받아 넘긴다 — 클라이언트 입력이 아니라 인증 컨텍스트가 원천이라는 계약(행위자를 본문으로 받지 않는다)은 그 경로가 지킨다. 시각은
 * 기록기가 아니라 DB가 찍는다.
 *
 * @param actorName 조작한 어드민 — 세션에서 온 값
 * @param action 조작 동사 — {@code section.create} 식의 «대상.행위» 두 마디
 * @param targetType 대상 종류 — 대상 테이블 이름을 쓴다
 * @param targetId 대상 식별자 — 대상이 행 하나가 아니면 null
 * @param targetLabel 조작 시점 대상 이름 스냅샷 — 삭제·개명 후에도 읽힐 표지
 * @param detail 조작 요지 — 생성은 핵심 필드, 수정은 바뀐 필드의 from→to. 없으면 빈 맵
 */
public record RecordAuditCommand(
    String actorName,
    String action,
    String targetType,
    Long targetId,
    String targetLabel,
    Map<String, Object> detail) {

  public RecordAuditCommand {
    detail = detail == null ? Map.of() : new LinkedHashMap<>(detail);
  }
}
