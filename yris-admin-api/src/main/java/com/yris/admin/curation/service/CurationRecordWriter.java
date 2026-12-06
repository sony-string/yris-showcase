package com.yris.admin.curation.service;

import com.yris.admin.crossdb.core.entity.CurationItem;
import com.yris.admin.crossdb.core.entity.CurationPublished;
import com.yris.admin.crossdb.core.entity.CurationReleaseEvent;
import com.yris.admin.crossdb.core.entity.CurationSection;
import com.yris.admin.crossdb.core.entity.Translation;
import com.yris.admin.crossdb.core.repository.CurationItemRepository;
import com.yris.admin.crossdb.core.repository.CurationPublishedRepository;
import com.yris.admin.crossdb.core.repository.CurationReleaseEventRepository;
import com.yris.admin.crossdb.core.repository.CurationSectionRepository;
import com.yris.admin.crossdb.core.repository.TranslationRepository;
import com.yris.admin.curation.dto.interdomain.result.CurationPageResult;
import com.yris.admin.curation.exception.CurationException;
import com.yris.admin.curation.service.CurationRequestValidator.ItemContent;
import com.yris.admin.curation.service.CurationRequestValidator.SectionContent;
import java.time.Clock;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

/**
 * 큐레이션의 {@code yris_core} 쓰기 경계 — 크로스 DB 쓰기는 반드시 별도 빈이어야 프록시가 경계를 만든다.
 *
 * <p><strong>항목·게시 구성은 전량 교체로 쓴다.</strong> 요청이 곧 전체 상태라(단층 편집) 부분 갱신을 조립하지 않는다 — 벌크 삭제(호출 즉시 DB 도달)
 * 뒤 요청 순서대로 다시 세우면 유니크 제약(순서·중복 작품) 곡예가 사라지고, 지워진 행의 번역은 DB 회수 트리거가 함께 지운다.
 *
 * <p><strong>없는 작품 검증은 DB가 최종 방어다.</strong> 항목의 작품 실존을 선조회하지 않는다 — FK 위반이 여기서 예외로 나오고, 슬러그 유니크 경합도
 * 같다. 제약 위반을 계약 슬러그로 푸는 것은 조작 흐름의 다음 단계({@code CurationService}) 몫이다.
 *
 * <p>감사 기록은 이 경계 안에 없다 — 조작이 커밋된 뒤 상위 계층이 별도 트랜잭션으로 적는다 — 시점·실패 규율의 정본은 {@link
 * com.yris.admin.audit.service.AuditRecorder}다.
 */
@Service
@RequiredArgsConstructor
@Transactional(transactionManager = "coreTransactionManager")
public class CurationRecordWriter {

  private final CurationSectionRepository curationSectionRepository;
  private final CurationItemRepository curationItemRepository;
  private final CurationPublishedRepository curationPublishedRepository;
  private final CurationReleaseEventRepository curationReleaseEventRepository;
  private final TranslationRepository translationRepository;
  private final CurationPageAssembler curationPageAssembler;
  private final ObjectMapper objectMapper;
  private final Clock clock;

  /**
   * 보관 상태의 새 섹션 — 슬러그 중복 409, 섹션 수 상한 400.
   *
   * <p>본문째 응답(생성 규약)의 재료를 <strong>같은 트랜잭션에서</strong> 조립해 돌려준다 — 커밋 뒤 별도 조회로 미루면 그 틈에 섹션이 지워졌을 때 성공한
   * 생성이 404로 나가는 어긋남이 생긴다.
   *
   * @return 막 만든 섹션의 페이지 모수 형태(보관 상태·항목 재료 포함)
   */
  public CurationPageResult.Section create(SectionContent content) {
    if (curationSectionRepository.count() >= CurationRequestValidator.MAX_SECTIONS) {
      throw CurationException.invalidRequest(
          "section limit reached (%d) — archive or delete one first"
              .formatted(CurationRequestValidator.MAX_SECTIONS));
    }
    if (curationSectionRepository.existsBySlug(content.slug())) {
      throw CurationException.slugConflict("slug already in use: " + content.slug());
    }
    Translation title =
        translationRepository.save(Translation.authored(content.titleKo(), content.titleEn()));
    CurationSection section =
        CurationSection.archived(content.slug(), title.getId(), clock.instant());
    if (content.subtitleKo() != null || content.subtitleEn() != null) {
      Translation subtitle =
          translationRepository.save(
              Translation.authored(content.subtitleKo(), content.subtitleEn()));
      section.attachSubtitle(subtitle.getId());
    }
    curationSectionRepository.save(section);
    insertItems(section.getId(), content.items());
    return assembleSection(section.getId());
  }

  /**
   * 저장의 감사 재료 — 바뀐 필드의 from→to와 항목 증감을 조작 흐름의 다음 단계가 요지로 굳힌다.
   *
   * @param oldSlug 저장 전 슬러그
   * @param oldTitleKo 저장 전 제목 한국어
   * @param oldTitleEn 저장 전 제목 영문 — 미저작이었으면 null
   * @param oldSubtitleKo 저장 전 부제 한국어 — 미저작이었으면 null
   * @param oldSubtitleEn 저장 전 부제 영문 — 미저작이었으면 null
   * @param oldAnimeIds 저장 전 항목의 작품 식별자 — 항목 증감 계산의 밑변
   * @param titleKo 저장 <strong>후</strong> 제목 한국어 — 감사 행의 이름 스냅샷이 된다
   */
  public record SaveOutcome(
      String oldSlug,
      String oldTitleKo,
      String oldTitleEn,
      String oldSubtitleKo,
      String oldSubtitleEn,
      List<Long> oldAnimeIds,
      String titleKo) {}

  /** 섹션 저장 — 한 트랜잭션으로 제목·부제·슬러그·항목 전체 상태를 요청대로 맞춘다. */
  public SaveOutcome save(long sectionId, SectionContent content) {
    CurationSection section = requireSection(sectionId);
    boolean published = curationPublishedRepository.existsById(sectionId);
    if (!section.getSlug().equals(content.slug())) {
      if (published) {
        throw CurationException.sectionPublished(
            "cannot change slug of a published section: " + sectionId);
      }
      if (curationSectionRepository.existsBySlugAndIdNot(content.slug(), sectionId)) {
        throw CurationException.slugConflict("slug already in use: " + content.slug());
      }
    }

    Translation title =
        translationRepository.findById(section.getTitleTranslationId()).orElseThrow();
    Translation subtitle =
        section.getSectionSubtitleTranslationId() == null
            ? null
            : translationRepository
                .findById(section.getSectionSubtitleTranslationId())
                .orElseThrow();
    SaveOutcome outcome =
        new SaveOutcome(
            section.getSlug(),
            title.getKoText(),
            title.getEnText(),
            subtitle == null ? null : subtitle.getKoText(),
            subtitle == null ? null : subtitle.getEnText(),
            curationItemRepository.findAnimeIdsBySectionId(sectionId),
            content.titleKo());

    section.rename(content.slug());
    title.updateTexts(content.titleKo(), content.titleEn());
    boolean hasSubtitle = content.subtitleKo() != null || content.subtitleEn() != null;
    if (hasSubtitle && subtitle == null) {
      Translation created =
          translationRepository.save(
              Translation.authored(content.subtitleKo(), content.subtitleEn()));
      section.attachSubtitle(created.getId());
    } else if (hasSubtitle) {
      subtitle.updateTexts(content.subtitleKo(), content.subtitleEn());
    } else if (subtitle != null) {
      // 포인터만 비운다 — 옛 번역 행은 DB 회수 트리거가 지운다.
      section.detachSubtitle();
    }

    curationItemRepository.deleteAllBySectionId(sectionId);
    insertItems(sectionId, content.items());
    section.touch(clock.instant());
    return outcome;
  }

  /**
   * 삭제의 감사 재료 — 삭제 시점 이름 스냅샷이 유일한 표지로 남는다.
   *
   * @param slug 삭제 시점 슬러그
   * @param titleKo 삭제 시점 제목 한국어 — 감사 행의 이름 스냅샷
   * @param itemCount 함께 지워진 항목 수
   */
  public record DeleteOutcome(String slug, String titleKo, long itemCount) {}

  /** 섹션 삭제 — 보관 상태만. 게시 중은 사전 판정 409이고 DB RESTRICT가 최후 방어다. */
  public DeleteOutcome delete(long sectionId) {
    CurationSection section = requireSection(sectionId);
    if (curationPublishedRepository.existsById(sectionId)) {
      throw CurationException.sectionPublished(
          "cannot delete a published section — archive it first: " + sectionId);
    }
    Translation title =
        translationRepository.findById(section.getTitleTranslationId()).orElseThrow();
    DeleteOutcome outcome =
        new DeleteOutcome(
            section.getSlug(),
            title.getKoText(),
            curationItemRepository.countBySectionId(sectionId));
    curationItemRepository.deleteAllBySectionId(sectionId);
    // 제목·부제 번역 행은 섹션 DELETE에 붙은 회수 트리거가 지운다.
    curationSectionRepository.delete(section);
    return outcome;
  }

  /**
   * 반영의 감사 재료.
   *
   * @param sectionCount 적용된 게시 구성의 섹션 수
   * @param sectionIds 적용 순서 그대로의 섹션 식별자
   */
  public record ApplyOutcome(int sectionCount, List<Long> sectionIds) {}

  /**
   * 게시 구성 반영 — 전량 교체와 이력 스냅샷이 <strong>같은 트랜잭션</strong>이다 — «기록 누락 0건» 수용 기준의 구현 지점이다.
   *
   * <p>미실존 식별자는 전체 거절이다(부분 적용 없음). 스냅샷은 소유 스키마의 문서 형태 그대로 snake_case 원소로 굳힌다.
   */
  public ApplyOutcome applyPublishedSet(List<Long> sectionIds, String actorName) {
    // 동시 반영을 직렬화한다 — 뒤 반영이 앞 반영의 커밋을 기다렸다가 그 위를 전량 교체해야
    // «뒤 커밋 승리»가 성립한다. 잠금 없이는 서로의 미커밋 행을 못 봐 순서 충돌이나 조용한 오적용이 된다.
    curationPublishedRepository.lockForReplace();
    Map<Long, CurationSection> sections = new LinkedHashMap<>();
    curationSectionRepository
        .findAllById(sectionIds)
        .forEach(section -> sections.put(section.getId(), section));
    List<Long> missing = sectionIds.stream().filter(id -> !sections.containsKey(id)).toList();
    if (!missing.isEmpty()) {
      throw CurationException.invalidRequest(
          "sectionIds reference missing sections (nothing was applied): " + missing);
    }

    curationPublishedRepository.deleteAllRows();
    List<Map<String, Object>> composition = new ArrayList<>(sectionIds.size());
    for (int order = 1; order <= sectionIds.size(); order++) {
      CurationSection section = sections.get(sectionIds.get(order - 1));
      curationPublishedRepository.save(CurationPublished.at(section.getId(), order));
      Translation title =
          translationRepository.findById(section.getTitleTranslationId()).orElseThrow();
      Map<String, Object> entry = new LinkedHashMap<>();
      entry.put("section_id", section.getId());
      entry.put("slug", section.getSlug());
      entry.put("title_ko", title.getKoText());
      entry.put("title_en", title.getEnText());
      entry.put("display_order", order);
      composition.add(entry);
    }
    curationReleaseEventRepository.save(
        CurationReleaseEvent.applied(actorName, objectMapper.writeValueAsString(composition)));
    return new ApplyOutcome(sectionIds.size(), sectionIds);
  }

  private CurationSection requireSection(long sectionId) {
    // 행 잠금으로 읽는다 — 같은 섹션의 동시 저장·삭제가 «전량 삭제 후 재삽입» 위에서 겹치지 않게 직렬화한다.
    return curationSectionRepository
        .findByIdForUpdate(sectionId)
        .orElseThrow(() -> CurationException.notFound("curation section not found: " + sectionId));
  }

  private CurationPageResult.Section assembleSection(long sectionId) {
    CurationSectionRepository.SectionRow row =
        curationSectionRepository.findPageRowBySectionId(sectionId).orElseThrow();
    List<CurationPageResult.Item> items =
        curationItemRepository.findRowsBySectionIds(List.of(sectionId)).stream()
            .map(curationPageAssembler::toItem)
            .toList();
    return curationPageAssembler.toSection(row, items);
  }

  private void insertItems(Long sectionId, List<ItemContent> items) {
    for (int order = 1; order <= items.size(); order++) {
      ItemContent item = items.get(order - 1);
      Long reasonTranslationId = null;
      if (item.reasonKo() != null || item.reasonEn() != null) {
        reasonTranslationId =
            translationRepository
                .save(Translation.authored(item.reasonKo(), item.reasonEn()))
                .getId();
      }
      curationItemRepository.save(
          CurationItem.composed(sectionId, item.animeId(), order, reasonTranslationId));
    }
  }
}
