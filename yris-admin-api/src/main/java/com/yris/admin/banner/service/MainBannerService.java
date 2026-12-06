package com.yris.admin.banner.service;

import com.yris.admin.audit.dto.interdomain.command.RecordAuditCommand;
import com.yris.admin.audit.service.AuditRecorder;
import com.yris.admin.banner.dto.interdomain.command.ChangeMainBannerSpotlightCommand;
import com.yris.admin.banner.dto.interdomain.command.DeleteMainBannerCommand;
import com.yris.admin.banner.dto.interdomain.command.ReplaceMainBannerSlotCommand;
import com.yris.admin.banner.dto.interdomain.command.SaveMainBannerCommand;
import com.yris.admin.banner.dto.interdomain.command.UploadMainBannerImageCommand;
import com.yris.admin.banner.dto.interdomain.result.MainBannerImageResult;
import com.yris.admin.banner.dto.interdomain.result.MainBannerResult;
import com.yris.admin.banner.dto.interdomain.result.MainBannerSlotEntryResult;
import com.yris.admin.banner.dto.interdomain.result.MainBannerSpotlightResult;
import com.yris.admin.banner.exception.MainBannerException;
import com.yris.admin.banner.service.MainBannerRecordWriter.ReplaceOutcome;
import com.yris.admin.banner.service.MainBannerRecordWriter.SpotlightOutcome;
import com.yris.admin.banner.service.MainBannerRecordWriter.UpdateOutcome;
import com.yris.admin.common.asset.AssetUrlAssembler;
import com.yris.admin.common.image.CoverImageValidator;
import com.yris.admin.common.image.ImageStore;
import com.yris.admin.common.image.ImageStoreException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/**
 * 메인 공지 배너 조작의 흐름 — core 쓰기 경계({@link MainBannerRecordWriter}) → (커밋 뒤) 감사 기록(SPEC-FDH-391 §4).
 *
 * <p><strong>이 빈에는 트랜잭션이 없다.</strong> 감사 기록은 조작이 커밋된 뒤 별도 트랜잭션으로 남는다 — 규율의 정본은 {@link
 * AuditRecorder}다.
 */
@Service
@RequiredArgsConstructor
public class MainBannerService {

  static final String TARGET_TYPE_BANNER = "main_banner";
  static final String TARGET_TYPE_PLACEMENT = "main_banner_placement";
  static final String TARGET_TYPE_CONFIG = "main_banner_config";

  /** 사진 키 몸통 — 저장소가 해시 세그먼트를 붙여 {@code main-banner/<uuid>/image.<hash>.img}를 돌려준다. */
  private static final String IMAGE_KEY_STEM = "main-banner/%s/image";

  private static final String UNTITLED_LABEL = "(제목 없음)";
  private static final String SPOTLIGHT_LABEL = "같이보기 섹션 스위치";

  private final MainBannerReader reader;
  private final MainBannerRecordWriter writer;
  private final AuditRecorder auditRecorder;
  private final ImageStore imageStore;
  private final AssetUrlAssembler assetUrlAssembler;

  public List<MainBannerResult> list() {
    return reader.list();
  }

  public MainBannerResult get(long bannerId) {
    return reader.get(bannerId);
  }

  public List<MainBannerSlotEntryResult> slot(String lang, String device) {
    return reader.slot(lang, device);
  }

  public MainBannerSpotlightResult spotlight() {
    return new MainBannerSpotlightResult(reader.spotlightOn());
  }

  /**
   * 사진 올리기 — 커버와 같은 검사기(5MB · JPEG/PNG/WebP 매직 바이트)로 보고 저장소에 넣는다. 행을 쓰지 않으므로 감사 기록이 없다 — 키가 배너에 걸리는
   * 순간(만들기·고치기)이 기록된다. 저장하지 않은 사진은 고아 객체로 남는다(SPEC §9).
   */
  public MainBannerImageResult uploadImage(UploadMainBannerImageCommand command) {
    String contentType = CoverImageValidator.requireSupportedImage(command.bytes());
    String key;
    try {
      key =
          imageStore.put(IMAGE_KEY_STEM.formatted(UUID.randomUUID()), command.bytes(), contentType);
    } catch (ImageStoreException exception) {
      throw MainBannerException.uploadFailed(exception.getMessage());
    }
    return new MainBannerImageResult(key, assetUrlAssembler.absoluteOrNull(key));
  }

  public MainBannerResult create(SaveMainBannerCommand command) {
    MainBannerResult created = writer.create(command);
    Map<String, Object> detail = new LinkedHashMap<>();
    detail.put("pcImageAssetKey", created.pcImageAssetKey());
    detail.put("mobileImageAssetKey", created.mobileImageAssetKey());
    detail.put("linkUrl", created.linkUrl());
    detail.put("text.ko.title", created.text().ko().title());
    detail.put("text.en.title", created.text().en().title());
    detail.put("startsAt", String.valueOf(created.startsAt()));
    detail.put("endsAt", created.endsAt() == null ? null : created.endsAt().toString());
    detail.put("placements", placementsOf(created));
    record(command.actorName(), "main_banner.create", created, detail);
    return created;
  }

  public MainBannerResult update(SaveMainBannerCommand command) {
    long bannerId = Objects.requireNonNull(command.bannerId(), "bannerId");
    UpdateOutcome outcome = writer.update(bannerId, command);
    MainBannerResult before = outcome.before();
    MainBannerResult after = outcome.after();
    Map<String, Object> changed = new LinkedHashMap<>();
    putChange(changed, "pcImageAssetKey", before.pcImageAssetKey(), after.pcImageAssetKey());
    putChange(
        changed, "mobileImageAssetKey", before.mobileImageAssetKey(), after.mobileImageAssetKey());
    putChange(changed, "linkUrl", before.linkUrl(), after.linkUrl());
    putCopyChanges(changed, "text.ko", before.text().ko(), after.text().ko());
    putCopyChanges(changed, "text.en", before.text().en(), after.text().en());
    putChange(changed, "startsAt", text(before.startsAt()), text(after.startsAt()));
    putChange(changed, "endsAt", text(before.endsAt()), text(after.endsAt()));
    putChange(changed, "placements", placementsOf(before), placementsOf(after));
    record(command.actorName(), "main_banner.update", after, Map.of("changed", changed));
    return after;
  }

  public void delete(DeleteMainBannerCommand command) {
    MainBannerResult deleted = writer.delete(command.bannerId());
    Map<String, Object> detail = new LinkedHashMap<>();
    detail.put("linkUrl", deleted.linkUrl());
    detail.put("placements", placementsOf(deleted));
    record(command.actorName(), "main_banner.delete", deleted, detail);
  }

  public List<MainBannerSlotEntryResult> replaceSlot(ReplaceMainBannerSlotCommand command) {
    ReplaceOutcome outcome =
        writer.replaceSlot(command.lang(), command.device(), command.bannerIds());
    Map<String, Object> detail = new LinkedHashMap<>();
    detail.put("lang", command.lang());
    detail.put("device", command.device());
    detail.put("from", outcome.previousBannerIds());
    detail.put("to", command.bannerIds());
    auditRecorder.record(
        new RecordAuditCommand(
            command.actorName(),
            "main_banner_slot.replace",
            TARGET_TYPE_PLACEMENT,
            null,
            "%s·%s".formatted(command.lang(), command.device()),
            detail));
    return outcome.entries();
  }

  /**
   * {@code enabled}가 불리언이 아니면(없음·null·문자열) 400 {@code invalid-request}이고 쓰지 않는다. 값이 그대로면 기록하지 않는다.
   */
  public MainBannerSpotlightResult changeSpotlight(ChangeMainBannerSpotlightCommand command) {
    if (command.enabled() == null || !command.enabled().isBoolean()) {
      throw MainBannerException.invalidRequest("enabled", "must be a boolean");
    }
    SpotlightOutcome outcome = writer.changeSpotlight(command.enabled().asBoolean());
    if (outcome.before() != outcome.after()) {
      Map<String, Object> change = new LinkedHashMap<>();
      change.put("from", outcome.before());
      change.put("to", outcome.after());
      auditRecorder.record(
          new RecordAuditCommand(
              command.actorName(),
              "main_banner_spotlight.change",
              TARGET_TYPE_CONFIG,
              null,
              SPOTLIGHT_LABEL,
              Map.of("spotlightOn", change)));
    }
    return new MainBannerSpotlightResult(outcome.after());
  }

  private void record(
      String actorName, String action, MainBannerResult banner, Map<String, Object> detail) {
    auditRecorder.record(
        new RecordAuditCommand(
            actorName, action, TARGET_TYPE_BANNER, banner.id(), label(banner), detail));
  }

  /** 감사 대상 이름 — 한국어 제목, 없으면 영어 제목, 둘 다 없으면 「제목 없음」(목록 화면과 같은 규칙). */
  private static String label(MainBannerResult banner) {
    if (banner.text().ko().title() != null) {
      return banner.text().ko().title();
    }
    return banner.text().en().title() == null ? UNTITLED_LABEL : banner.text().en().title();
  }

  /** 문구 칸마다 {@code text.ko.title} 식 이름으로 바뀐 것만 싣는다 — 본문의 {@code field} 이름과 같다. */
  private static void putCopyChanges(
      Map<String, Object> changed,
      String prefix,
      MainBannerResult.Copy from,
      MainBannerResult.Copy to) {
    putChange(changed, prefix + ".title", from.title(), to.title());
    putChange(changed, prefix + ".description", from.description(), to.description());
    putChange(changed, prefix + ".ctaLabel", from.ctaLabel(), to.ctaLabel());
  }

  /** {@code ko·pc 3} 식 요약 — 이력 화면이 그대로 읽는다. */
  private static List<String> placementsOf(MainBannerResult banner) {
    return banner.placements().stream()
        .map(p -> "%s·%s %d".formatted(p.lang(), p.device(), p.position()))
        .toList();
  }

  private static String text(Object value) {
    return value == null ? null : value.toString();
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
}
