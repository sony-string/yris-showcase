package com.yris.admin.noticesnackbar.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.Mockito.verifyNoInteractions;

import com.yris.admin.audit.dto.interdomain.command.RecordAuditCommand;
import com.yris.admin.audit.service.AuditRecorder;
import com.yris.admin.common.exception.ErrorCode;
import com.yris.admin.crossdb.core.entity.NoticeSnackbarConfig;
import com.yris.admin.crossdb.core.entity.NoticeSnackbarEntityFixtures;
import com.yris.admin.noticesnackbar.dto.interdomain.command.ChangeNoticeSnackbarEnabledCommand;
import com.yris.admin.noticesnackbar.dto.interdomain.command.SaveNoticeSnackbarCommand;
import com.yris.admin.noticesnackbar.dto.interdomain.result.NoticeSnackbarResult;
import com.yris.admin.noticesnackbar.exception.NoticeSnackbarException;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.JsonNodeFactory;

/**
 * 공지 스낵바 저장의 판정 — {@code content_updated_at}이 언제 움직이는가, 켜기 409, 감사 요지(core-web #237 계약). 쓰기 경계는
 * 실물이고 행 읽기만 가짜다. 트랜잭션·실제 DB 값은 통합 테스트({@code NoticeSnackbarIT})가 본다.
 */
@ExtendWith(MockitoExtension.class)
class NoticeSnackbarServiceTest {

  private static final JsonNodeFactory JSON = JsonNodeFactory.instance;
  private static final String ACTOR = "admin-example";
  private static final Instant SEEDED = Instant.parse("2026-11-01T00:00:00Z");
  private static final Instant EARLIER = Instant.parse("2026-11-10T09:00:00.123456Z");

  /** 나노초가 섞인 시계 — 저장 시각이 마이크로초로 잘리는지 본다(표 정밀도와 같아야 저장 응답과 다음 조회가 같다). */
  private static final Instant CLOCK_NOW = Instant.parse("2026-11-16T12:00:00.123456789Z");

  private static final Instant NOW = Instant.parse("2026-11-16T12:00:00.123456Z");
  private static final String MESSAGE = "Yris를 쓰면서 느낀 점을 들려주세요. 3분이면 끝나요!";
  private static final String URL = "https://forms.gle/example";

  @Mock private NoticeSnackbarReader reader;
  @Mock private AuditRecorder auditRecorder;

  private NoticeSnackbarService service() {
    NoticeSnackbarRecordWriter writer =
        new NoticeSnackbarRecordWriter(reader, Clock.fixed(CLOCK_NOW, ZoneOffset.UTC));
    return new NoticeSnackbarService(reader, writer, auditRecorder);
  }

  private NoticeSnackbarConfig seedRow(NoticeSnackbarConfig config) {
    given(reader.config()).willReturn(config);
    return config;
  }

  @Test
  @DisplayName("첫 저장 — 문구·주소가 바뀌어 contentUpdatedAt·updatedAt 둘 다 지금(마이크로초)이고 스위치는 그대로 꺼짐이다")
  void firstSaveMovesContentTimestamp() {
    NoticeSnackbarConfig config = seedRow(NoticeSnackbarEntityFixtures.seeded(SEEDED));

    NoticeSnackbarResult result = service().save(save("  " + MESSAGE + " ", " " + URL));

    assertThat(result).isEqualTo(new NoticeSnackbarResult(false, MESSAGE, URL, NOW, NOW));
    assertThat(config)
        .extracting(
            NoticeSnackbarConfig::getMessage,
            NoticeSnackbarConfig::getUrl,
            NoticeSnackbarConfig::getContentUpdatedAt,
            NoticeSnackbarConfig::getUpdatedAt)
        .containsExactly(MESSAGE, URL, NOW, NOW);
  }

  @Test
  @DisplayName("문구만 바뀌어도 contentUpdatedAt이 움직이고, 주소만 바뀌어도 움직인다")
  void eitherFieldMovesContentTimestamp() {
    seedRow(NoticeSnackbarEntityFixtures.config(true, MESSAGE, URL, EARLIER, EARLIER));
    assertThat(service().save(save("새 문구", URL)).contentUpdatedAt()).isEqualTo(NOW);

    seedRow(NoticeSnackbarEntityFixtures.config(true, MESSAGE, URL, EARLIER, EARLIER));
    assertThat(service().save(save(MESSAGE, "https://forms.gle/other")).contentUpdatedAt())
        .isEqualTo(NOW);
  }

  @Test
  @DisplayName("같은 문구·주소로 다시 저장하면(앞뒤 공백만 다름) contentUpdatedAt은 그대로, updatedAt만 움직이고 감사는 남기지 않는다")
  void sameContentKeepsContentTimestamp() {
    seedRow(NoticeSnackbarEntityFixtures.config(true, MESSAGE, URL, EARLIER, EARLIER));

    NoticeSnackbarResult result = service().save(save(" " + MESSAGE + "\n", URL + " "));

    assertThat(result).isEqualTo(new NoticeSnackbarResult(true, MESSAGE, URL, EARLIER, NOW));
    verifyNoInteractions(auditRecorder);
  }

  @Test
  @DisplayName("저장 감사 — 바뀐 칸만 {from, to}로 남고 행위자는 세션 값이다")
  void auditsChangedFieldsOnly() {
    seedRow(NoticeSnackbarEntityFixtures.config(false, MESSAGE, URL, EARLIER, EARLIER));

    service().save(save("새 문구", URL));

    RecordAuditCommand audit = capturedAudit();
    assertThat(audit.actorName()).isEqualTo(ACTOR);
    assertThat(audit.action()).isEqualTo(NoticeSnackbarService.ACTION_CHANGE);
    assertThat(audit.targetType()).isEqualTo(NoticeSnackbarService.TARGET_TYPE);
    assertThat(audit.targetId()).isNull();
    assertThat(audit.targetLabel()).isEqualTo("공지 스낵바");
    assertThat(audit.detail())
        .containsExactly(Map.entry("message", Map.of("from", MESSAGE, "to", "새 문구")));
  }

  @Test
  @DisplayName("저장 형식 위반은 400이고 행을 읽지도 쓰지도 않는다")
  void invalidSaveTouchesNothing() {
    assertThatThrownBy(() -> service().save(save(MESSAGE, "forms.gle/x")))
        .isInstanceOfSatisfying(
            NoticeSnackbarException.class,
            exception -> assertThat(exception.getProperties()).containsEntry("field", "url"));
    assertThatThrownBy(() -> service().save(save("   ", URL)))
        .isInstanceOfSatisfying(
            NoticeSnackbarException.class,
            exception -> assertThat(exception.getProperties()).containsEntry("field", "message"));
    verifyNoInteractions(reader, auditRecorder);
  }

  @Test
  @DisplayName("켜기 — 문구·주소가 있으면 켜지고 updatedAt만 움직인다, contentUpdatedAt은 그대로다(닫았던 사용자에게 다시 뜨지 않는다)")
  void enablingKeepsContentTimestamp() {
    NoticeSnackbarConfig config =
        seedRow(NoticeSnackbarEntityFixtures.config(false, MESSAGE, URL, EARLIER, EARLIER));

    NoticeSnackbarResult result = service().changeEnabled(enabled(JSON.booleanNode(true)));

    assertThat(result).isEqualTo(new NoticeSnackbarResult(true, MESSAGE, URL, EARLIER, NOW));
    assertThat(config.isEnabled()).isTrue();
    RecordAuditCommand audit = capturedAudit();
    assertThat(audit.action()).isEqualTo(NoticeSnackbarService.ACTION_ENABLED_CHANGE);
    assertThat(audit.detail())
        .containsExactly(Map.entry("enabled", Map.of("from", false, "to", true)));
  }

  @Test
  @DisplayName("켜기 — 저장된 문구나 주소가 비었으면 409 notice-snackbar-empty이고 쓰지 않는다")
  void enablingEmptyIsConflict() {
    for (NoticeSnackbarConfig config :
        new NoticeSnackbarConfig[] {
          NoticeSnackbarEntityFixtures.seeded(SEEDED),
          NoticeSnackbarEntityFixtures.config(false, MESSAGE, "", SEEDED, SEEDED),
          NoticeSnackbarEntityFixtures.config(false, "", URL, SEEDED, SEEDED),
        }) {
      seedRow(config);

      assertThatThrownBy(() -> service().changeEnabled(enabled(JSON.booleanNode(true))))
          .isInstanceOfSatisfying(
              NoticeSnackbarException.class,
              exception ->
                  assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.NOTICE_SNACKBAR_EMPTY));
      assertThat(config.isEnabled()).isFalse();
      assertThat(config.getUpdatedAt()).isEqualTo(SEEDED);
    }
    verifyNoInteractions(auditRecorder);
  }

  @Test
  @DisplayName("끄기 — 문구·주소가 비어 있어도 된다")
  void disablingEmptyIsAllowed() {
    seedRow(NoticeSnackbarEntityFixtures.seeded(SEEDED));

    NoticeSnackbarResult result = service().changeEnabled(enabled(JSON.booleanNode(false)));

    assertThat(result).isEqualTo(new NoticeSnackbarResult(false, "", "", SEEDED, NOW));
    verifyNoInteractions(auditRecorder);
  }

  @Test
  @DisplayName("스위치가 불리언이 아니면 400이고 행을 읽지 않는다")
  void invalidEnabledTouchesNothing() {
    assertThatThrownBy(() -> service().changeEnabled(enabled(JSON.stringNode("true"))))
        .isInstanceOfSatisfying(
            NoticeSnackbarException.class,
            exception -> {
              assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.INVALID_REQUEST);
              assertThat(exception.getProperties()).containsEntry("field", "enabled");
            });
    verifyNoInteractions(reader, auditRecorder);
  }

  private RecordAuditCommand capturedAudit() {
    ArgumentCaptor<RecordAuditCommand> captor = ArgumentCaptor.forClass(RecordAuditCommand.class);
    then(auditRecorder).should().record(captor.capture());
    return captor.getValue();
  }

  private static SaveNoticeSnackbarCommand save(String message, String url) {
    return new SaveNoticeSnackbarCommand(JSON.stringNode(message), JSON.stringNode(url), ACTOR);
  }

  private static ChangeNoticeSnackbarEnabledCommand enabled(JsonNode enabled) {
    return new ChangeNoticeSnackbarEnabledCommand(enabled, ACTOR);
  }
}
