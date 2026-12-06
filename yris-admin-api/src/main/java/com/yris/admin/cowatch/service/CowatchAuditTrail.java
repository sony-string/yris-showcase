package com.yris.admin.cowatch.service;

import com.yris.admin.audit.dto.interdomain.command.RecordAuditCommand;
import com.yris.admin.audit.service.AuditRecorder;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.stereotype.Component;

/**
 * 같이보기 이력 한 줄 — 쓰기 빈이 돌아온(커밋된) 뒤 흐름 빈이 부른다(LD-5, {@code CurationService} 선례).
 *
 * <p>기록은 best-effort다. 실패해도 조작 결과는 그대로 응답하고 {@code AuditRecorder}가 ERROR 로그와 실패 카운터를 남긴다(SD-14).
 */
@Component
public class CowatchAuditTrail {

  private final AuditRecorder auditRecorder;

  public CowatchAuditTrail(AuditRecorder auditRecorder) {
    this.auditRecorder = auditRecorder;
  }

  /** 성공 줄 — {@code outcome} 칸이 없다. */
  public void succeeded(
      String actorName,
      String action,
      Long cowatchTitleId,
      String label,
      Map<String, Object> detail) {
    auditRecorder.record(
        new RecordAuditCommand(
            actorName, action, CowatchAuditActions.TARGET_TYPE, cowatchTitleId, label, detail));
  }

  /**
   * 실패 줄 — 같은 {@code action}에 {@code outcome FAILED}·{@code stage}·{@code code}(§3.7).
   *
   * @param extra 알면 {@code netflixTitleId}, 작품 추가면 {@code tmdbId}
   */
  public void failed(
      String actorName,
      String action,
      Long cowatchTitleId,
      String label,
      String stage,
      String code,
      Map<String, Object> extra) {
    Map<String, Object> detail = new LinkedHashMap<>();
    detail.put("outcome", "FAILED");
    detail.put("stage", stage);
    detail.put("code", code);
    detail.putAll(extra);
    auditRecorder.record(
        new RecordAuditCommand(
            actorName, action, CowatchAuditActions.TARGET_TYPE, cowatchTitleId, label, detail));
  }
}
