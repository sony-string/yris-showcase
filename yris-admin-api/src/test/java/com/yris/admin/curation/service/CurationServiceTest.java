package com.yris.admin.curation.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.entry;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;

import com.yris.admin.audit.dto.interdomain.command.RecordAuditCommand;
import com.yris.admin.audit.service.AuditRecorder;
import com.yris.admin.common.exception.ErrorCode;
import com.yris.admin.curation.dto.interdomain.command.ApplyPublishedSetCommand;
import com.yris.admin.curation.dto.interdomain.command.CreateSectionCommand;
import com.yris.admin.curation.dto.interdomain.command.CreateSectionCommand.ItemInput;
import com.yris.admin.curation.dto.interdomain.command.DeleteSectionCommand;
import com.yris.admin.curation.dto.interdomain.command.SaveSectionCommand;
import com.yris.admin.curation.dto.interdomain.result.CurationPageResult;
import com.yris.admin.curation.exception.CurationException;
import com.yris.admin.curation.service.CurationRecordWriter.ApplyOutcome;
import com.yris.admin.curation.service.CurationRecordWriter.DeleteOutcome;
import com.yris.admin.curation.service.CurationRecordWriter.SaveOutcome;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.dao.DataIntegrityViolationException;

/**
 * 조작 흐름 — 선검증 → 쓰기 → (성공 확인 후) 감사. 협력자를 전부 목으로 세워 <strong>순서와 조립</strong>만 본다.
 *
 * <p>여기서 지키는 규율이 둘이다. 하나는 «실패하면 기록기까지 오지 않는다»로, 유령 감사 행이 남지 않는 근거가 이 순서 하나뿐이다. 다른 하나는 감사 요지의 조립 —
 * 조작이 커밋된 뒤에는 무엇이 바뀌었는지 되물을 곳이 없어, 쓰기 경계가 돌려준 옛 값과 요청 값을 여기서 맞대는 것이 유일한 기회다.
 *
 * <p>DB 제약 위반의 슬러그 매핑도 여기 있다. 판별 축이 제약 <strong>이름</strong>이라 아는 이름 셋만 계약 슬러그로 풀고, 모르는 위반은 400으로
 * 위장하지 않는다.
 */
class CurationServiceTest {

  private static final String ACTOR = "admin-example";
  private static final long SECTION_ID = 12L;

  private final CurationPageReader curationPageReader = mock(CurationPageReader.class);
  private final CurationReleaseReader curationReleaseReader = mock(CurationReleaseReader.class);
  private final CurationRecordWriter curationRecordWriter = mock(CurationRecordWriter.class);
  private final AuditRecorder auditRecorder = mock(AuditRecorder.class);

  private final CurationService service =
      new CurationService(
          curationPageReader, curationReleaseReader, curationRecordWriter, auditRecorder);

  @Nested
  @DisplayName("생성")
  class Create {

    @Test
    @DisplayName("검증에 걸린 요청은 쓰기에도 감사에도 닿지 않는다")
    void rejectsBeforeWriting() {
      assertRejected(
          () -> service.create(command("Beginner_Friendly", "입문용")), ErrorCode.INVALID_REQUEST);

      then(curationRecordWriter).shouldHaveNoInteractions();
      then(auditRecorder).shouldHaveNoInteractions();
    }

    @Test
    @DisplayName("쓰기 경계가 조립해 돌려준 본문을 그대로 낸다")
    void answersWithTheStoredSection() {
      CurationPageResult.Section stored = section();
      given(curationRecordWriter.create(any())).willReturn(stored);

      assertThat(service.create(command("beginner-friendly", "입문용"))).isSameAs(stored);
    }

    /** 이름 스냅샷이 제목 ko인 것은 섹션이 개명·삭제된 뒤 이 행에서 사람이 읽을 표지가 그것뿐이기 때문이다. */
    @Test
    @DisplayName("감사 이벤트에 동사·대상·이름 스냅샷·슬러그와 제목이 실린다")
    void recordsCreateEvent() {
      given(curationRecordWriter.create(any())).willReturn(section());

      service.create(
          new CreateSectionCommand(
              "beginner-friendly", "입문용", "Beginner Friendly", null, null, List.of(), ACTOR));

      RecordAuditCommand recorded = capturedAudit();
      assertThat(recorded.actorName()).isEqualTo(ACTOR);
      assertThat(recorded.action()).isEqualTo("section.create");
      assertThat(recorded.targetType()).isEqualTo("curation_section");
      assertThat(recorded.targetId()).isEqualTo(SECTION_ID);
      assertThat(recorded.targetLabel()).isEqualTo("입문용");
      assertThat(recorded.detail())
          .containsExactly(
              entry("slug", "beginner-friendly"),
              entry("titleKo", "입문용"),
              entry("titleEn", "Beginner Friendly"));
    }

    @Test
    @DisplayName("미저작 영문 제목은 요지에 null로 남는다")
    void keepsUnauthoredEnglishAsNull() {
      given(curationRecordWriter.create(any())).willReturn(section());

      service.create(command("beginner-friendly", "입문용"));

      assertThat(capturedAudit().detail()).containsEntry("titleEn", null);
    }

    private static CreateSectionCommand command(String slug, String titleKo) {
      return new CreateSectionCommand(slug, titleKo, null, null, null, List.of(), ACTOR);
    }
  }

  @Nested
  @DisplayName("저장")
  class Save {

    @Test
    @DisplayName("섹션 식별자가 양수가 아니면 읽기 전에 거절한다")
    void rejectsNonPositiveSectionId() {
      assertRejected(() -> service.save(command(null, "입문용")), ErrorCode.INVALID_REQUEST);
      assertRejected(() -> service.save(command(0L, "입문용")), ErrorCode.INVALID_REQUEST);
      assertRejected(() -> service.save(command(-3L, "입문용")), ErrorCode.INVALID_REQUEST);

      then(curationRecordWriter).shouldHaveNoInteractions();
      then(auditRecorder).shouldHaveNoInteractions();
    }

    @Test
    @DisplayName("검증에 걸린 요청은 쓰기에도 감사에도 닿지 않는다")
    void rejectsBeforeWriting() {
      assertRejected(() -> service.save(command(SECTION_ID, "  ")), ErrorCode.INVALID_REQUEST);

      then(curationRecordWriter).shouldHaveNoInteractions();
      then(auditRecorder).shouldHaveNoInteractions();
    }

    /** 안 바뀐 필드까지 실으면 요지가 요청 사본이 된다 — 나중에 «무엇이 달라졌나»를 다시 계산해야 한다. */
    @Test
    @DisplayName("바뀐 필드만 from→to로 싣는다")
    void recordsOnlyChangedFields() {
      given(curationRecordWriter.save(anyLong(), any()))
          .willReturn(
              new SaveOutcome(
                  "beginner-friendly", "입문용", null, "처음 보는 사람에게", null, List.of(), "새 이름"));

      service.save(
          new SaveSectionCommand(
              SECTION_ID, "beginner-friendly", "새 이름", null, "처음 보는 사람에게", null, List.of(), ACTOR));

      RecordAuditCommand recorded = capturedAudit();
      assertThat(recorded.action()).isEqualTo("section.update");
      assertThat(recorded.targetType()).isEqualTo("curation_section");
      assertThat(recorded.targetId()).isEqualTo(SECTION_ID);
      assertThat(recorded.targetLabel()).as("이름 스냅샷은 저장 후의 제목이다").isEqualTo("새 이름");

      Map<String, Object> changed = changed(recorded.detail());
      assertThat(changed).as("슬러그·부제는 그대로다").containsOnlyKeys("titleKo");
      assertThat(change(changed, "titleKo"))
          .containsExactly(entry("from", "입문용"), entry("to", "새 이름"));
    }

    @Test
    @DisplayName("항목 증감은 추가·제거된 작품 식별자 요약으로 싣는다")
    void summarizesItemChanges() {
      given(curationRecordWriter.save(anyLong(), any()))
          .willReturn(
              new SaveOutcome(
                  "beginner-friendly", "입문용", null, null, null, List.of(21L, 33L), "입문용"));

      service.save(
          new SaveSectionCommand(
              SECTION_ID,
              "beginner-friendly",
              "입문용",
              null,
              null,
              null,
              List.of(new ItemInput(33L, null, null), new ItemInput(47L, null, null)),
              ACTOR));

      Map<String, Object> detail = capturedAudit().detail();
      assertThat(changed(detail)).as("저작 텍스트는 그대로다").isEmpty();
      assertThat(items(detail))
          .containsExactly(entry("added", List.of(47L)), entry("removed", List.of(21L)));
    }

    /** 순서만 바뀐 저장에까지 항목 키를 달면 이력 훑기가 «실제로 구성이 바뀐 저장»을 골라내지 못한다. */
    @Test
    @DisplayName("항목 증감이 없으면 항목 키 자체를 달지 않는다")
    void omitsItemsKeyWithoutChange() {
      given(curationRecordWriter.save(anyLong(), any()))
          .willReturn(
              new SaveOutcome(
                  "beginner-friendly", "입문용", null, null, null, List.of(21L, 33L), "입문용"));

      service.save(
          new SaveSectionCommand(
              SECTION_ID,
              "beginner-friendly",
              "입문용",
              null,
              null,
              null,
              List.of(new ItemInput(33L, null, null), new ItemInput(21L, null, null)),
              ACTOR));

      assertThat(capturedAudit().detail()).doesNotContainKey("items");
    }

    @Test
    @DisplayName("부제를 새로 달거나 지운 것도 from→to로 남는다")
    void recordsSubtitleTransitions() {
      given(curationRecordWriter.save(anyLong(), any()))
          .willReturn(
              new SaveOutcome("beginner-friendly", "입문용", null, "옛 부제", null, List.of(), "입문용"));

      service.save(
          new SaveSectionCommand(
              SECTION_ID, "beginner-friendly", "입문용", null, null, null, List.of(), ACTOR));

      Map<String, Object> changed = changed(capturedAudit().detail());
      assertThat(changed).containsOnlyKeys("subtitleKo");
      assertThat(change(changed, "subtitleKo"))
          .containsExactly(entry("from", "옛 부제"), entry("to", null));
    }

    private static SaveSectionCommand command(Long sectionId, String titleKo) {
      return new SaveSectionCommand(
          sectionId, "beginner-friendly", titleKo, null, null, null, List.of(), ACTOR);
    }
  }

  @Nested
  @DisplayName("삭제")
  class Delete {

    @Test
    @DisplayName("섹션 식별자가 양수가 아니면 읽기 전에 거절한다")
    void rejectsNonPositiveSectionId() {
      assertRejected(
          () -> service.delete(new DeleteSectionCommand(null, ACTOR)), ErrorCode.INVALID_REQUEST);
      assertRejected(
          () -> service.delete(new DeleteSectionCommand(0L, ACTOR)), ErrorCode.INVALID_REQUEST);

      then(curationRecordWriter).shouldHaveNoInteractions();
      then(auditRecorder).shouldHaveNoInteractions();
    }

    /** 행이 사라진 뒤라 이름·슬러그·건수를 되물을 곳이 없다 — 쓰기 경계가 돌려준 스냅샷이 유일한 원천이다. */
    @Test
    @DisplayName("감사 이벤트에 삭제 시점 이름과 슬러그·항목 수가 실린다")
    void recordsDeleteEvent() {
      given(curationRecordWriter.delete(SECTION_ID))
          .willReturn(new DeleteOutcome("beginner-friendly", "입문용", 3L));

      service.delete(new DeleteSectionCommand(SECTION_ID, ACTOR));

      RecordAuditCommand recorded = capturedAudit();
      assertThat(recorded.actorName()).isEqualTo(ACTOR);
      assertThat(recorded.action()).isEqualTo("section.delete");
      assertThat(recorded.targetType()).isEqualTo("curation_section");
      assertThat(recorded.targetId()).isEqualTo(SECTION_ID);
      assertThat(recorded.targetLabel()).isEqualTo("입문용");
      assertThat(recorded.detail())
          .containsOnly(entry("slug", "beginner-friendly"), entry("itemCount", 3L));
    }
  }

  @Nested
  @DisplayName("게시 구성 반영")
  class ApplyPublishedSet {

    @Test
    @DisplayName("검증에 걸린 목록은 쓰기에도 감사에도 닿지 않는다")
    void rejectsBeforeWriting() {
      assertRejected(
          () -> service.applyPublishedSet(new ApplyPublishedSetCommand(List.of(3L, 3L), ACTOR)),
          ErrorCode.INVALID_REQUEST);

      then(curationRecordWriter).shouldHaveNoInteractions();
      then(auditRecorder).shouldHaveNoInteractions();
    }

    /** 대상이 행 하나가 아니라 구성 전체라 식별자가 없다 — 고정 문구가 사람이 읽을 표지를 대신한다. */
    @Test
    @DisplayName("감사 이벤트는 대상 식별자 없이 건수와 순서를 싣는다")
    void recordsApplyEvent() {
      given(curationRecordWriter.applyPublishedSet(any(), anyString()))
          .willReturn(new ApplyOutcome(3, List.of(9L, 2L, 5L)));

      service.applyPublishedSet(new ApplyPublishedSetCommand(List.of(9L, 2L, 5L), ACTOR));

      RecordAuditCommand recorded = capturedAudit();
      assertThat(recorded.action()).isEqualTo("release.apply");
      assertThat(recorded.targetType()).isEqualTo("curation_published");
      assertThat(recorded.targetId()).isNull();
      assertThat(recorded.targetLabel()).isEqualTo("게시 구성");
      assertThat(recorded.detail())
          .containsExactly(entry("sectionCount", 3), entry("sectionIds", List.of(9L, 2L, 5L)));
    }

    @Test
    @DisplayName("전량 비우기도 반영이라 이벤트가 남는다")
    void recordsClearAll() {
      given(curationRecordWriter.applyPublishedSet(any(), anyString()))
          .willReturn(new ApplyOutcome(0, List.of()));

      service.applyPublishedSet(new ApplyPublishedSetCommand(List.of(), ACTOR));

      assertThat(capturedAudit().detail())
          .containsExactly(entry("sectionCount", 0), entry("sectionIds", List.of()));
    }

    /** null 원소는 커맨드 방어 복사에서 죽지 않고 검증기까지 살아와야 500이 아니라 400이 된다. */
    @Test
    @DisplayName("null 원소가 섞인 목록은 400으로 거절된다")
    void rejectsNullElementBeforeWriting() {
      assertRejected(
          () ->
              service.applyPublishedSet(
                  new ApplyPublishedSetCommand(Arrays.asList(1L, null), ACTOR)),
          ErrorCode.INVALID_REQUEST);

      then(curationRecordWriter).shouldHaveNoInteractions();
      then(auditRecorder).shouldHaveNoInteractions();
    }
  }

  @Nested
  @DisplayName("DB 제약 위반의 슬러그 매핑")
  class ConstraintMapping {

    @Test
    @DisplayName("작품 FK 위반은 400 invalid-request다")
    void mapsAnimeForeignKey() {
      willThrow(violation("curation_item_anime_id_fkey"))
          .given(curationRecordWriter)
          .save(anyLong(), any());

      assertRejected(() -> service.save(saveCommand()), ErrorCode.INVALID_REQUEST);
    }

    @Test
    @DisplayName("슬러그 유니크 위반은 409 slug-conflict다")
    void mapsSlugUnique() {
      willThrow(violation("curation_section_slug_key")).given(curationRecordWriter).create(any());

      assertRejected(() -> service.create(createCommand()), ErrorCode.SLUG_CONFLICT);
    }

    @Test
    @DisplayName("게시 RESTRICT 위반은 409 section-published다")
    void mapsPublishedRestrict() {
      willThrow(violation("curation_published_section_id_fkey"))
          .given(curationRecordWriter)
          .delete(SECTION_ID);

      assertRejected(
          () -> service.delete(new DeleteSectionCommand(SECTION_ID, ACTOR)),
          ErrorCode.SECTION_PUBLISHED);
    }

    /** 모르는 위반을 400으로 접으면 서버 결함이 «요청이 잘못됐다»로 위장돼 원인 추적이 끊긴다. */
    @Test
    @DisplayName("모르는 제약 위반은 그대로 다시 던진다")
    void rethrowsUnknownConstraint() {
      DataIntegrityViolationException unknown = violation("some_other_table_pkey");
      willThrow(unknown).given(curationRecordWriter).create(any());

      assertThatThrownBy(() -> service.create(createCommand())).isSameAs(unknown);
    }

    @Test
    @DisplayName("제약 위반으로 끝난 조작은 감사에 남지 않는다")
    void leavesNoAuditOnFailure() {
      willThrow(violation("curation_section_slug_key")).given(curationRecordWriter).create(any());

      assertRejected(() -> service.create(createCommand()), ErrorCode.SLUG_CONFLICT);

      then(auditRecorder).should(never()).record(any());
    }

    private static DataIntegrityViolationException violation(String constraintName) {
      return new DataIntegrityViolationException(
          "could not execute statement [ERROR: violates constraint \"%s\"]"
              .formatted(constraintName));
    }

    private static CreateSectionCommand createCommand() {
      return new CreateSectionCommand(
          "beginner-friendly", "입문용", null, null, null, List.of(), ACTOR);
    }

    private static SaveSectionCommand saveCommand() {
      return new SaveSectionCommand(
          SECTION_ID,
          "beginner-friendly",
          "입문용",
          null,
          null,
          null,
          List.of(new ItemInput(999L, null, null)),
          ACTOR);
    }
  }

  private static CurationPageResult.Section section() {
    return new CurationPageResult.Section(
        SECTION_ID,
        "beginner-friendly",
        "입문용",
        null,
        null,
        null,
        null,
        Instant.parse("2026-08-14T03:00:00Z"),
        List.of());
  }

  private RecordAuditCommand capturedAudit() {
    ArgumentCaptor<RecordAuditCommand> captor = ArgumentCaptor.forClass(RecordAuditCommand.class);
    then(auditRecorder).should().record(captor.capture());
    return captor.getValue();
  }

  private static Map<String, Object> changed(Map<String, Object> detail) {
    return nested(detail, "changed");
  }

  private static Map<String, Object> items(Map<String, Object> detail) {
    return nested(detail, "items");
  }

  private static Map<String, Object> change(Map<String, Object> changed, String field) {
    return nested(changed, field);
  }

  @SuppressWarnings("unchecked")
  private static Map<String, Object> nested(Map<String, Object> parent, String key) {
    return (Map<String, Object>) parent.get(key);
  }

  private static void assertRejected(ThrowingCallable callable, ErrorCode expected) {
    assertThatThrownBy(callable)
        .isInstanceOf(CurationException.class)
        .extracting(exception -> ((CurationException) exception).getErrorCode())
        .isEqualTo(expected);
  }
}
