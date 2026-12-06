package com.yris.admin.curation.service;

import com.yris.admin.audit.dto.interdomain.command.RecordAuditCommand;
import com.yris.admin.audit.service.AuditRecorder;
import com.yris.admin.curation.dto.interdomain.command.ApplyPublishedSetCommand;
import com.yris.admin.curation.dto.interdomain.command.CreateSectionCommand;
import com.yris.admin.curation.dto.interdomain.command.DeleteSectionCommand;
import com.yris.admin.curation.dto.interdomain.command.SaveSectionCommand;
import com.yris.admin.curation.dto.interdomain.query.CurationPageQuery;
import com.yris.admin.curation.dto.interdomain.result.CurationPageResult;
import com.yris.admin.curation.dto.interdomain.result.CurationReleasesResult;
import com.yris.admin.curation.exception.CurationException;
import com.yris.admin.curation.service.CurationRecordWriter.ApplyOutcome;
import com.yris.admin.curation.service.CurationRecordWriter.DeleteOutcome;
import com.yris.admin.curation.service.CurationRecordWriter.SaveOutcome;
import com.yris.admin.curation.service.CurationRequestValidator.SectionContent;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;

/**
 * 큐레이션 조작의 흐름 — 선검증 → core 쓰기 경계 → (커밋 확인 후) 감사 기록.
 *
 * <p><strong>이 빈에는 트랜잭션이 없다.</strong> core 조작은 {@link CurationRecordWriter}의 경계에서 닫히고, 감사 기록은 그 커밋이
 * 확인된 뒤(쓰기 호출이 정상 반환한 뒤) 별도 트랜잭션으로 남는다 — 조작이 실패하면 기록기까지 오지 않으므로 유령 기록이 없고, 기록이 실패해도 조작은 유지된다 — 그
 * 규율의 정본은 {@link AuditRecorder}다.
 *
 * <p>DB가 최종 방어인 제약 위반(없는 작품 FK·슬러그 유니크 경합·게시 RESTRICT)은 여기서 계약 슬러그로 푼다 — 제약 이름이 판별 축이다.
 */
@Service
@RequiredArgsConstructor
public class CurationService {

  private static final String TARGET_TYPE_SECTION = "curation_section";
  private static final String TARGET_TYPE_PUBLISHED = "curation_published";
  private static final String RELEASE_TARGET_LABEL = "게시 구성";

  private static final String ANIME_FK_CONSTRAINT = "curation_item_anime_id_fkey";
  private static final String SLUG_UNIQUE_CONSTRAINT = "curation_section_slug_key";
  private static final String PUBLISHED_FK_CONSTRAINT = "curation_published_section_id_fkey";

  private final CurationPageReader curationPageReader;
  private final CurationReleaseReader curationReleaseReader;
  private final CurationRecordWriter curationRecordWriter;
  private final AuditRecorder auditRecorder;

  public CurationPageResult page(CurationPageQuery query) {
    return curationPageReader.page(
        CurationRequestValidator.status(query.status()),
        CurationRequestValidator.searchText(query.query()));
  }

  public CurationReleasesResult releases() {
    return curationReleaseReader.recent();
  }

  public CurationPageResult.Section create(CreateSectionCommand command) {
    SectionContent content = sectionContent(command);
    CurationPageResult.Section section;
    try {
      section = curationRecordWriter.create(content);
    } catch (DataIntegrityViolationException exception) {
      throw asContractFailure(exception);
    }
    Map<String, Object> detail = new LinkedHashMap<>();
    detail.put("slug", content.slug());
    detail.put("titleKo", content.titleKo());
    detail.put("titleEn", content.titleEn());
    auditRecorder.record(
        new RecordAuditCommand(
            command.actorName(),
            "section.create",
            TARGET_TYPE_SECTION,
            section.sectionId(),
            content.titleKo(),
            detail));
    return section;
  }

  public void save(SaveSectionCommand command) {
    long sectionId = requireSectionId(command.sectionId());
    SectionContent content =
        CurationRequestValidator.sectionContent(
            command.slug(),
            command.titleKo(),
            command.titleEn(),
            command.subtitleKo(),
            command.subtitleEn(),
            command.items());
    SaveOutcome outcome;
    try {
      outcome = curationRecordWriter.save(sectionId, content);
    } catch (DataIntegrityViolationException exception) {
      throw asContractFailure(exception);
    }
    auditRecorder.record(
        new RecordAuditCommand(
            command.actorName(),
            "section.update",
            TARGET_TYPE_SECTION,
            sectionId,
            content.titleKo(),
            updateDetail(outcome, content)));
  }

  public void delete(DeleteSectionCommand command) {
    long sectionId = requireSectionId(command.sectionId());
    DeleteOutcome outcome;
    try {
      outcome = curationRecordWriter.delete(sectionId);
    } catch (DataIntegrityViolationException exception) {
      throw asContractFailure(exception);
    }
    auditRecorder.record(
        new RecordAuditCommand(
            command.actorName(),
            "section.delete",
            TARGET_TYPE_SECTION,
            sectionId,
            outcome.titleKo(),
            Map.of("slug", outcome.slug(), "itemCount", outcome.itemCount())));
  }

  public void applyPublishedSet(ApplyPublishedSetCommand command) {
    List<Long> sectionIds = CurationRequestValidator.publishedSet(command.sectionIds());
    ApplyOutcome outcome;
    try {
      outcome = curationRecordWriter.applyPublishedSet(sectionIds, command.actorName());
    } catch (DataIntegrityViolationException exception) {
      throw asContractFailure(exception);
    }
    Map<String, Object> detail = new LinkedHashMap<>();
    detail.put("sectionCount", outcome.sectionCount());
    detail.put("sectionIds", outcome.sectionIds());
    auditRecorder.record(
        new RecordAuditCommand(
            command.actorName(),
            "release.apply",
            TARGET_TYPE_PUBLISHED,
            null,
            RELEASE_TARGET_LABEL,
            detail));
  }

  private static SectionContent sectionContent(CreateSectionCommand command) {
    return CurationRequestValidator.sectionContent(
        command.slug(),
        command.titleKo(),
        command.titleEn(),
        command.subtitleKo(),
        command.subtitleEn(),
        command.items());
  }

  private static long requireSectionId(Long sectionId) {
    if (sectionId == null || sectionId <= 0) {
      throw CurationException.invalidRequest("sectionId must be a positive identifier");
    }
    return sectionId;
  }

  /** 저장 요지 — 바뀐 필드만 from→to로 싣고, 항목은 추가·제거된 작품 식별자 요약이다. */
  private static Map<String, Object> updateDetail(SaveOutcome outcome, SectionContent content) {
    Map<String, Object> changed = new LinkedHashMap<>();
    putChange(changed, "slug", outcome.oldSlug(), content.slug());
    putChange(changed, "titleKo", outcome.oldTitleKo(), content.titleKo());
    putChange(changed, "titleEn", outcome.oldTitleEn(), content.titleEn());
    putChange(changed, "subtitleKo", outcome.oldSubtitleKo(), content.subtitleKo());
    putChange(changed, "subtitleEn", outcome.oldSubtitleEn(), content.subtitleEn());

    List<Long> newAnimeIds = content.items().stream().map(item -> item.animeId()).toList();
    List<Long> added =
        newAnimeIds.stream().filter(id -> !outcome.oldAnimeIds().contains(id)).toList();
    List<Long> removed =
        outcome.oldAnimeIds().stream().filter(id -> !newAnimeIds.contains(id)).toList();

    Map<String, Object> detail = new LinkedHashMap<>();
    detail.put("changed", changed);
    if (!added.isEmpty() || !removed.isEmpty()) {
      Map<String, Object> items = new LinkedHashMap<>();
      items.put("added", added);
      items.put("removed", removed);
      detail.put("items", items);
    }
    return detail;
  }

  private static void putChange(Map<String, Object> changed, String field, Object from, Object to) {
    if (Objects.equals(from, to)) {
      return;
    }
    Map<String, Object> change = new LinkedHashMap<>();
    change.put("from", from);
    change.put("to", to);
    changed.put(field, change);
  }

  /**
   * DB 제약 위반을 계약 슬러그로 푼다 — 판별 축은 제약 이름이다. 아는 제약이 아니면 그대로 다시 던져 5xx로 드러낸다(모르는 실패를 400으로 위장하지 않는다).
   */
  private static RuntimeException asContractFailure(DataIntegrityViolationException exception) {
    String message = String.valueOf(exception.getMostSpecificCause().getMessage());
    if (message.contains(ANIME_FK_CONSTRAINT)) {
      return CurationException.invalidRequest("items[].animeId references a missing anime");
    }
    if (message.contains(SLUG_UNIQUE_CONSTRAINT)) {
      return CurationException.slugConflict("slug already in use");
    }
    if (message.contains(PUBLISHED_FK_CONSTRAINT)) {
      // 같은 제약이 두 방향에서 걸린다: 게시 행 INSERT가 걸리면 그 섹션이 사라진 것이고(반영 경합),
      // 섹션 DELETE가 걸리면 게시 중이라 막힌 것이다. 방향을 안 가르면 «없는 섹션»에 «보관 후
      // 재시도»라는 수행 불가능한 안내가 나간다.
      if (message.contains("insert or update")) {
        return CurationException.invalidRequest(
            "sectionIds reference missing sections (nothing was applied)");
      }
      return CurationException.sectionPublished("section is published — archive it first");
    }
    return exception;
  }
}
