package com.yris.admin.banner.service;

import com.yris.admin.audit.dto.interdomain.command.RecordAuditCommand;
import com.yris.admin.audit.service.AuditRecorder;
import com.yris.admin.banner.dto.interdomain.command.ReplaceEventListCommand;
import com.yris.admin.banner.dto.interdomain.result.EventListItemResult;
import com.yris.admin.banner.service.EventListRecordWriter.ReplaceOutcome;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/**
 * 이벤트 목록(어드민 「편성 › 이벤트 목록」, core-web #179)의 흐름 — core 쓰기 경계({@link EventListRecordWriter}) → (커밋 뒤)
 * 감사 기록. 메인 배너 칸 순서 교체와 같은 모양이다.
 *
 * <p><strong>이 빈에는 트랜잭션이 없다.</strong> 감사 기록은 조작이 커밋된 뒤 별도 트랜잭션으로 남는다 — 규율의 정본은 {@link
 * AuditRecorder}다.
 */
@Service
@RequiredArgsConstructor
public class EventListService {

  static final String TARGET_TYPE = "event_list_item";
  static final String ACTION_REPLACE = "event_list.replace";
  private static final String LABEL = "이벤트 목록";

  private final EventListReader reader;
  private final EventListRecordWriter writer;
  private final AuditRecorder auditRecorder;

  /** 순서 오름차순. */
  public List<EventListItemResult> list() {
    return reader.items();
  }

  /** 목록 통째 교체 — 응답은 교체 뒤 목록(조회와 같은 모양)이다. 바뀐 것이 없어도 기록한다(칸 순서 교체와 같다). */
  public List<EventListItemResult> replace(ReplaceEventListCommand command) {
    ReplaceOutcome outcome = writer.replace(command.items());
    Map<String, Object> detail = new LinkedHashMap<>();
    detail.put("from", summary(outcome.before()));
    detail.put("to", summary(outcome.after()));
    auditRecorder.record(
        new RecordAuditCommand(
            command.actorName(), ACTION_REPLACE, TARGET_TYPE, null, LABEL, detail));
    return outcome.after();
  }

  /** {@code [{bannerId, isNew}, …]} — 순서대로. 이력 화면이 그대로 읽는다. */
  private static List<Map<String, Object>> summary(List<EventListItemResult> items) {
    return items.stream()
        .map(
            item -> {
              Map<String, Object> entry = new LinkedHashMap<>();
              entry.put("bannerId", item.bannerId());
              entry.put("isNew", item.isNew());
              return entry;
            })
        .toList();
  }
}
