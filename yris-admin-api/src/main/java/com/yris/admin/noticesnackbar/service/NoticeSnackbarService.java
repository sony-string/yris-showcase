package com.yris.admin.noticesnackbar.service;

import com.yris.admin.audit.dto.interdomain.command.RecordAuditCommand;
import com.yris.admin.audit.service.AuditRecorder;
import com.yris.admin.noticesnackbar.dto.interdomain.command.ChangeNoticeSnackbarEnabledCommand;
import com.yris.admin.noticesnackbar.dto.interdomain.command.SaveNoticeSnackbarCommand;
import com.yris.admin.noticesnackbar.dto.interdomain.result.NoticeSnackbarResult;
import com.yris.admin.noticesnackbar.service.NoticeSnackbarRecordWriter.Outcome;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/**
 * 설문 공지 스낵바(어드민 「편성 › 공지 스낵바」, core-web #237)의 흐름 — 본문 검증 → core 쓰기 경계({@link
 * NoticeSnackbarRecordWriter}) → (커밋 뒤) 감사 기록.
 *
 * <p><strong>이 빈에는 트랜잭션이 없다.</strong> 감사 기록은 조작이 커밋된 뒤 별도 트랜잭션으로 남는다 — 규율의 정본은 {@link
 * AuditRecorder}다. 값이 그대로인 저장은 기록하지 않는다(메인 배너 스위치와 같다).
 */
@Service
@RequiredArgsConstructor
public class NoticeSnackbarService {

  static final String TARGET_TYPE = "notice_snackbar_config";
  static final String ACTION_CHANGE = "notice_snackbar.change";
  static final String ACTION_ENABLED_CHANGE = "notice_snackbar_enabled.change";
  private static final String LABEL = "공지 스낵바";

  private final NoticeSnackbarReader reader;
  private final NoticeSnackbarRecordWriter writer;
  private final AuditRecorder auditRecorder;

  public NoticeSnackbarResult get() {
    return reader.current();
  }

  /**
   * 문구·주소 저장. 형식 위반은 400이고 쓰지 않는다. 둘 중 하나라도 바뀌면 {@code contentUpdatedAt}이 움직여 사용자가 닫았던 스낵바가 다시 보인다
   * — 스위치는 건드리지 않는다.
   */
  public NoticeSnackbarResult save(SaveNoticeSnackbarCommand command) {
    String message = NoticeSnackbarRequestValidator.message(command.message());
    String url = NoticeSnackbarRequestValidator.url(command.url());
    Outcome outcome = writer.saveContent(message, url);
    Map<String, Object> detail = new LinkedHashMap<>();
    putChange(detail, "message", outcome.before().message(), outcome.after().message());
    putChange(detail, "url", outcome.before().url(), outcome.after().url());
    if (!detail.isEmpty()) {
      record(command.actorName(), ACTION_CHANGE, detail);
    }
    return outcome.after();
  }

  /**
   * 켜기·끄기. {@code enabled}가 불리언이 아니면 400, 켜려는데 문구나 주소가 비었으면 409 {@code notice-snackbar-empty}이고 쓰지
   * 않는다. {@code contentUpdatedAt}은 움직이지 않는다 — 스위치만 바꿔서는 닫았던 스낵바가 다시 뜨지 않는다.
   */
  public NoticeSnackbarResult changeEnabled(ChangeNoticeSnackbarEnabledCommand command) {
    boolean enabled = NoticeSnackbarRequestValidator.enabled(command.enabled());
    Outcome outcome = writer.changeEnabled(enabled);
    Map<String, Object> detail = new LinkedHashMap<>();
    putChange(detail, "enabled", outcome.before().enabled(), outcome.after().enabled());
    if (!detail.isEmpty()) {
      record(command.actorName(), ACTION_ENABLED_CHANGE, detail);
    }
    return outcome.after();
  }

  private void record(String actorName, String action, Map<String, Object> detail) {
    auditRecorder.record(
        new RecordAuditCommand(actorName, action, TARGET_TYPE, null, LABEL, detail));
  }

  /** 바뀐 칸만 {@code {from, to}}로 싣는다. */
  private static void putChange(Map<String, Object> detail, String key, Object from, Object to) {
    if (Objects.equals(from, to)) {
      return;
    }
    Map<String, Object> change = new LinkedHashMap<>();
    change.put("from", from);
    change.put("to", to);
    detail.put(key, change);
  }
}
