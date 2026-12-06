package com.yris.admin.audit.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.BDDMockito.then;
import static org.mockito.Mockito.mock;

import com.yris.admin.audit.dto.interdomain.command.RecordAuditCommand;
import com.yris.admin.audit.entity.AdminAuditLog;
import com.yris.admin.audit.repository.AdminAuditLogRepository;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import tools.jackson.databind.ObjectMapper;

/**
 * 이벤트 한 줄이 저장 형태로 옮겨지는 지점 — 요지를 JSON 문서로 굳히는 것이 여기서 벌어지는 유일한 변환이다.
 *
 * <p>직렬화기는 목이 아니라 실물을 쓴다. 요지의 값 모양(문자열·수·목록·null 섞임)이 그대로 문서가 되는지가 검사 대상인데, 목으로 가리면 그 변환이 검사에서 통째로
 * 빠진다.
 */
class AuditLogWriterTest {

  private final AdminAuditLogRepository adminAuditLogRepository =
      mock(AdminAuditLogRepository.class);

  private final AuditLogWriter writer =
      new AuditLogWriter(adminAuditLogRepository, new ObjectMapper());

  @Test
  @DisplayName("행위자·동사·대상·이름 스냅샷이 그대로 행이 된다")
  void copiesEventFieldsOntoTheRow() {
    writer.write(
        new RecordAuditCommand(
            "admin-example", "section.create", "curation_section", 12L, "입문용", Map.of()));

    AdminAuditLog saved = savedRow();
    assertThat(saved.getActorName()).isEqualTo("admin-example");
    assertThat(saved.getAction()).isEqualTo("section.create");
    assertThat(saved.getTargetType()).isEqualTo("curation_section");
    assertThat(saved.getTargetId()).isEqualTo(12L);
    assertThat(saved.getTargetLabel()).isEqualTo("입문용");
  }

  /** 빈 문서 {@code {}}를 적으면 «요지가 없는 조작»과 «요지가 비어 있는 조작»이 같은 값으로 보인다. */
  @Test
  @DisplayName("요지가 없으면 문서 대신 null을 적는다")
  void writesNullForEmptyDetail() {
    writer.write(
        new RecordAuditCommand(
            "admin-example", "release.apply", "curation_published", null, "게시 구성", null));

    AdminAuditLog saved = savedRow();
    assertThat(saved.getDetail()).isNull();
    assertThat(saved.getTargetId()).as("대상이 행 하나가 아니면 식별자가 없다").isNull();
  }

  @Test
  @DisplayName("요지는 받은 순서 그대로 JSON 문서가 된다")
  void serializesDetailAsJson() {
    Map<String, Object> detail = new LinkedHashMap<>();
    detail.put("slug", "beginner-friendly");
    detail.put("titleKo", "입문용");
    detail.put("titleEn", null);

    writer.write(
        new RecordAuditCommand(
            "admin-example", "section.create", "curation_section", 12L, "입문용", detail));

    assertThat(savedRow().getDetail())
        .isEqualTo("{\"slug\":\"beginner-friendly\",\"titleKo\":\"입문용\",\"titleEn\":null}");
  }

  @Test
  @DisplayName("중첩 요지도 구조를 지킨 채 문서가 된다")
  void serializesNestedDetail() {
    Map<String, Object> items = new LinkedHashMap<>();
    items.put("added", List.of(47L));
    items.put("removed", List.of(21L));
    Map<String, Object> detail = new LinkedHashMap<>();
    detail.put("changed", Map.of());
    detail.put("items", items);

    writer.write(
        new RecordAuditCommand(
            "admin-example", "section.update", "curation_section", 12L, "입문용", detail));

    assertThat(savedRow().getDetail())
        .isEqualTo("{\"changed\":{},\"items\":{\"added\":[47],\"removed\":[21]}}");
  }

  private AdminAuditLog savedRow() {
    ArgumentCaptor<AdminAuditLog> captor = ArgumentCaptor.forClass(AdminAuditLog.class);
    then(adminAuditLogRepository).should().save(captor.capture());
    return captor.getValue();
  }
}
