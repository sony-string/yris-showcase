package com.yris.admin.policy.service;

import com.yris.admin.audit.dto.interdomain.command.RecordAuditCommand;
import com.yris.admin.audit.dto.interdomain.query.AuditLogPageQuery;
import com.yris.admin.audit.dto.interdomain.result.AuditLogPageResult;
import com.yris.admin.audit.service.AuditLogQueryService;
import com.yris.admin.audit.service.AuditRecorder;
import com.yris.admin.policy.dto.interdomain.command.CreatePolicyVersionCommand;
import com.yris.admin.policy.dto.interdomain.command.DeletePolicyVersionCommand;
import com.yris.admin.policy.dto.interdomain.command.PublishPolicyVersionCommand;
import com.yris.admin.policy.dto.interdomain.command.SavePolicyVersionCommand;
import com.yris.admin.policy.dto.interdomain.query.PolicyVersionQuery;
import com.yris.admin.policy.dto.interdomain.result.PolicyListResult;
import com.yris.admin.policy.dto.interdomain.result.PolicyVersionResult;
import com.yris.admin.policy.entity.PolicyDraft;
import com.yris.admin.policy.exception.PolicyException;
import com.yris.admin.policy.service.PolicyCoreReader.CoreVersion;
import com.yris.admin.policy.service.PolicyCoreReader.CoreVersionDetail;
import com.yris.admin.policy.service.PolicyCoreReader.NewVersionBasis;
import com.yris.admin.policy.service.PolicyCoreWriter.PublishStep;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;

/**
 * 약관·처리방침 버전 관리의 흐름 — 검증 → 쓰기 경계 → (커밋 뒤) 기록(SPEC §3.4).
 *
 * <p><strong>이 빈에는 트랜잭션이 없다.</strong> core 와 admin 쓰기는 각자의 경계({@link PolicyCoreWriter}·{@link
 * PolicyDraftWriter})에서 닫히고 core 가 먼저다(cross-database §4-4). 기록은 쓰기 커밋 뒤 {@link AuditRecorder}로 남고,
 * 실패는 넘긴다(LD-1).
 *
 * <p><strong>상태는 저장하지 않고 여기서 정한다</strong>(ARCH §4): 작성 중 = 열린 작성본, 시행 중 = 시행 시각이 지난 core 버전 중 번호
 * 최대, 그 밖의 core 버전 = 지난 버전. 판정 시각은 {@link Clock}이다.
 *
 * <p>버전별 기록은 그 버전이 된 작성본 id 로 건다 — 작성 중이면 지금 작성본, 시행된 버전이면 같은 번호로 시행 닫힌 작성본이다. SQL 로 넣은 버전은 작성본이 없어
 * 기록도 없다(PRD US-1.2).
 */
@Service
@RequiredArgsConstructor
public class PolicyService {

  /** 잔해(core 에 같은 번호가 있는데 열린 작성본) 카운터 — ARCH §7 · cross-database §4-4 5항. */
  public static final String STALE_DRAFT_METER = "yris.policy.draft.stale";

  /** 버전 하나의 기록 상한 — 넘으면 최근 것만 나간다(SPEC §8). */
  static final int HISTORY_LIMIT = 500;

  static final String TARGET_TYPE = "policy_draft";
  static final String ACTION_CREATE = "policy_draft.create";
  static final String ACTION_SAVE = "policy_draft.save";
  static final String ACTION_PUBLISH = "policy_draft.publish";

  static final String STATUS_DRAFT = "DRAFT";
  static final String STATUS_ACTIVE = "ACTIVE";
  static final String STATUS_SUPERSEDED = "SUPERSEDED";

  private static final Map<String, String> HISTORY_ACTIONS =
      Map.of(ACTION_CREATE, "CREATE", ACTION_SAVE, "SAVE", ACTION_PUBLISH, "PUBLISH");

  /** 작성 중 행이 같은 번호의 core 행보다 앞이다(잔해일 때만 겹친다). */
  private static final Comparator<PolicyListResult.VersionItem> LIST_ORDER =
      Comparator.comparingInt(PolicyListResult.VersionItem::version)
          .reversed()
          .thenComparing(item -> !STATUS_DRAFT.equals(item.status()));

  private static final Logger LOG = LoggerFactory.getLogger(PolicyService.class);

  private static final String OPEN_DRAFT_UNIQUE = "uk_policy_draft_open";

  private final PolicyCoreReader policyCoreReader;
  private final PolicyDraftReader policyDraftReader;
  private final PolicyCoreWriter policyCoreWriter;
  private final PolicyDraftWriter policyDraftWriter;
  private final AuditRecorder auditRecorder;
  private final AuditLogQueryService auditLogQueryService;
  private final MeterRegistry meterRegistry;
  private final Clock clock;

  // ─────────────────────────── 조회 ───────────────────────────

  /** 두 정책의 버전 목록(FR-2). 정책 행이 없으면 빈 {@code versions}다. */
  public PolicyListResult list() {
    Instant now = clock.instant();
    Map<Long, AuditLogPageResult.Entry> publishes = latestByTarget(ACTION_PUBLISH);
    Map<Long, AuditLogPageResult.Entry> saves = latestByTarget(ACTION_SAVE);
    List<PolicyListResult.PolicyItem> policies = new ArrayList<>();
    for (String slug : PolicyRequestValidator.SLUGS) {
      policies.add(listOne(slug, now, publishes, saves));
    }
    return new PolicyListResult(policies);
  }

  /**
   * 버전 하나(FR-3) — 그 번호의 열린 작성본이 있으면 그것을, 없으면 core 버전을 낸다.
   *
   * @throws PolicyException 모르는 슬러그 400, 둘 다 없으면 404
   */
  public PolicyVersionResult version(PolicyVersionQuery query) {
    String slug = PolicyRequestValidator.slug(query.slug());
    int version = query.version();
    long policyId = requirePolicyId(slug, version);

    Optional<PolicyDraft> draft =
        policyDraftReader.open(policyId).filter(open -> open.getVersion() == version);
    if (draft.isPresent()) {
      if (policyCoreReader.exists(policyId, version)) {
        reportStale(slug, version);
      }
      return draftResult(slug, draft.get());
    }

    CoreVersionDetail core =
        policyCoreReader
            .version(policyId, version, clock.instant())
            .orElseThrow(() -> notFound(slug, version));
    List<PolicyVersionResult.HistoryItem> history =
        policyDraftReader
            .published(policyId, version)
            .map(published -> history(published.getId()))
            .orElse(List.of());
    return new PolicyVersionResult(
        slug,
        version,
        core.active() ? STATUS_ACTIVE : STATUS_SUPERSEDED,
        core.publishedAt(),
        core.bodyKo(),
        core.bodyEn(),
        history);
  }

  // ─────────────────────────── 쓰기 ───────────────────────────

  /**
   * 「새 버전」(FR-4) — core 정책 행 만들기 → 작성본 INSERT → CREATE 기록.
   *
   * @throws PolicyException 모르는 슬러그 400, 열린 작성본이 있으면 409 {@code policy-draft-exists}
   */
  public PolicyVersionResult create(CreatePolicyVersionCommand command) {
    String slug = PolicyRequestValidator.slug(command.slug());
    long policyId = policyCoreWriter.ensurePolicy(slug);
    NewVersionBasis basis = policyCoreReader.newVersionBasis(policyId, clock.instant());

    PolicyDraft draft;
    try {
      draft =
          policyDraftWriter.create(policyId, basis.nextVersion(), basis.bodyKo(), basis.bodyEn());
    } catch (DataIntegrityViolationException exception) {
      throw asContractFailure(exception, slug);
    }
    record(command.actorName(), ACTION_CREATE, draft.getId(), slug, draft.getVersion());
    return draftResult(slug, draft);
  }

  /**
   * 작성 중 저장(FR-5) — 전체 교체, 잠금 없이 나중 저장이 남는다(SD-6).
   *
   * @throws PolicyException 모르는 슬러그 400, 시행된 번호면 409 {@code policy-version-published}, 그 번호의 열린
   *     작성본이 없으면 404
   */
  public PolicyVersionResult save(SavePolicyVersionCommand command) {
    String slug = PolicyRequestValidator.slug(command.slug());
    int version = command.version();
    String bodyKo = PolicyRequestValidator.body(command.bodyKo());
    String bodyEn = PolicyRequestValidator.body(command.bodyEn());
    long policyId = requirePolicyId(slug, version);
    rejectPublished(policyId, slug, version);

    long draftId =
        policyDraftWriter
            .save(policyId, version, bodyKo, bodyEn)
            .orElseThrow(() -> notFound(slug, version));
    record(command.actorName(), ACTION_SAVE, draftId, slug, version);
    return new PolicyVersionResult(
        slug, version, STATUS_DRAFT, null, bodyKo, bodyEn, history(draftId));
  }

  /**
   * 작성 중 삭제(FR-5) — 지우지 않고 닫는다, 본문은 남는다(SD-9). 기록을 남기지 않는다.
   *
   * @throws PolicyException 모르는 슬러그 400, 시행된 번호면 409 {@code policy-version-published}, 그 번호의 열린
   *     작성본이 없으면 404
   */
  public void delete(DeletePolicyVersionCommand command) {
    String slug = PolicyRequestValidator.slug(command.slug());
    int version = command.version();
    long policyId = requirePolicyId(slug, version);
    rejectPublished(policyId, slug, version);
    policyDraftWriter.closeDeleted(policyId, version).orElseThrow(() -> notFound(slug, version));
  }

  /**
   * «지금 시행»(FR-7, LD-2) — core 잠금·검사·버전과 본문 INSERT → 작성본 시행 닫기 → PUBLISH 기록.
   *
   * <p>번호가 이미 core 에 있으면 core 를 건너뛰고, 작성본이 없거나 본문이 같으면 그 작성본을 닫은 뒤 409다. 그래서 닫기에서 실패한 시행을 다시 누르면
   * 잔해가 정리된다(ARCH §7). 409로 끝난 시행은 기록하지 않는다.
   *
   * @throws PolicyException 모르는 슬러그 400, 그 번호의 작성 중·시행 버전이 없으면 404, 본문이 비면 409 {@code
   *     policy-body-missing}, 이미 시행됐으면 409 {@code policy-version-published}, 다른 본문이 있으면 409 {@code
   *     policy-version-conflict}
   */
  public PolicyVersionResult publish(PublishPolicyVersionCommand command) {
    String slug = PolicyRequestValidator.slug(command.slug());
    int version = command.version();
    PublishStep step = policyCoreWriter.publish(slug, version);

    if (step.kind() == PublishStep.Kind.ALREADY_PUBLISHED) {
      if (step.draftId() != null) {
        policyDraftWriter.closePublished(step.draftId());
      }
      throw PolicyException.versionPublished(
          "%s v%d is already published".formatted(slug, version));
    }
    policyDraftWriter.closePublished(step.draftId());
    record(command.actorName(), ACTION_PUBLISH, step.draftId(), slug, version);
    return new PolicyVersionResult(
        slug,
        version,
        STATUS_ACTIVE,
        step.publishedAt(),
        step.bodyKo(),
        step.bodyEn(),
        history(step.draftId()));
  }

  // ─────────────────────────── 목록 조립 ───────────────────────────

  private PolicyListResult.PolicyItem listOne(
      String slug,
      Instant now,
      Map<Long, AuditLogPageResult.Entry> publishes,
      Map<Long, AuditLogPageResult.Entry> saves) {
    Optional<Long> policyId = policyCoreReader.policyId(slug);
    if (policyId.isEmpty()) {
      return new PolicyListResult.PolicyItem(slug, List.of());
    }
    List<CoreVersion> coreVersions = policyCoreReader.versions(policyId.get(), now);
    Map<Integer, Long> publishedDraftIds =
        policyDraftReader.allPublished(policyId.get()).stream()
            .collect(Collectors.toMap(PolicyDraft::getVersion, PolicyDraft::getId));

    List<PolicyListResult.VersionItem> rows = new ArrayList<>();
    for (CoreVersion core : coreVersions) {
      Long draftId = publishedDraftIds.get(core.version());
      AuditLogPageResult.Entry publish = draftId == null ? null : publishes.get(draftId);
      AuditLogPageResult.Entry save = draftId == null ? null : saves.get(draftId);
      rows.add(
          new PolicyListResult.VersionItem(
              core.version(),
              core.active() ? STATUS_ACTIVE : STATUS_SUPERSEDED,
              core.publishedAt(),
              publish == null ? null : publish.actorName(),
              save == null ? null : save.actorName(),
              save == null ? null : save.createdAt()));
    }
    policyDraftReader
        .open(policyId.get())
        .ifPresent(
            draft -> {
              if (coreVersions.stream().anyMatch(core -> core.version() == draft.getVersion())) {
                reportStale(slug, draft.getVersion());
              }
              AuditLogPageResult.Entry save = saves.get(draft.getId());
              rows.add(
                  new PolicyListResult.VersionItem(
                      draft.getVersion(),
                      STATUS_DRAFT,
                      null,
                      null,
                      save == null ? null : save.actorName(),
                      save == null ? null : save.createdAt()));
            });
    rows.sort(LIST_ORDER);
    return new PolicyListResult.PolicyItem(slug, rows);
  }

  /**
   * 그 동사의 기록을 작성본 id 별 최신 한 줄로 — 목록의 {@code publishedBy}·{@code lastSaved*} 재료(SPEC §3.3).
   *
   * <p>기록은 최신순으로 오므로 id 별 첫 줄이 최신이다.
   */
  private Map<Long, AuditLogPageResult.Entry> latestByTarget(String action) {
    AuditLogPageResult page =
        auditLogQueryService.page(
            new AuditLogPageQuery(TARGET_TYPE, null, action, 1, HISTORY_LIMIT));
    Map<Long, AuditLogPageResult.Entry> latest = new HashMap<>();
    for (AuditLogPageResult.Entry entry : page.entries()) {
      if (entry.targetId() != null) {
        latest.putIfAbsent(entry.targetId(), entry);
      }
    }
    return latest;
  }

  // ─────────────────────────── 공통 ───────────────────────────

  private PolicyVersionResult draftResult(String slug, PolicyDraft draft) {
    return new PolicyVersionResult(
        slug,
        draft.getVersion(),
        STATUS_DRAFT,
        null,
        draft.getBodyKo(),
        draft.getBodyEn(),
        history(draft.getId()));
  }

  /** 작성본 하나의 기록, 시간순 — 최신 {@value #HISTORY_LIMIT}건을 받아 뒤집는다. */
  private List<PolicyVersionResult.HistoryItem> history(long draftId) {
    List<AuditLogPageResult.Entry> newestFirst =
        auditLogQueryService
            .page(new AuditLogPageQuery(TARGET_TYPE, draftId, null, 1, HISTORY_LIMIT))
            .entries();
    List<PolicyVersionResult.HistoryItem> history = new ArrayList<>(newestFirst.size());
    for (int index = newestFirst.size() - 1; index >= 0; index--) {
      AuditLogPageResult.Entry entry = newestFirst.get(index);
      String action = HISTORY_ACTIONS.get(entry.action());
      if (action != null) {
        history.add(
            new PolicyVersionResult.HistoryItem(action, entry.actorName(), entry.createdAt()));
      }
    }
    return history;
  }

  /** 쓰기 커밋 뒤 기록 한 줄 — 실패는 기록기가 삼킨다(LD-1). */
  private void record(String actorName, String action, long draftId, String slug, int version) {
    Map<String, Object> detail = new LinkedHashMap<>();
    detail.put("slug", slug);
    detail.put("version", version);
    auditRecorder.record(
        new RecordAuditCommand(
            actorName, action, TARGET_TYPE, draftId, "%s v%d".formatted(slug, version), detail));
  }

  private long requirePolicyId(String slug, int version) {
    return policyCoreReader.policyId(slug).orElseThrow(() -> notFound(slug, version));
  }

  private void rejectPublished(long policyId, String slug, int version) {
    if (policyCoreReader.exists(policyId, version)) {
      throw PolicyException.versionPublished(
          "%s v%d is published — its body is locked".formatted(slug, version));
    }
  }

  /** 잔해를 만났다 — 고치지 않고 드러내기만 한다(SPEC §2 잔해 감지). 다시 시행하면 닫힌다. */
  private void reportStale(String slug, int version) {
    LOG.warn(
        "정책 작성본 잔해 — core 에 같은 번호가 있는데 작성본이 열려 있다. 같은 버전을 다시 시행하면 닫힌다. slug={} version={}",
        slug,
        version);
    meterRegistry.counter(STALE_DRAFT_METER, "slug", slug).increment();
  }

  private static PolicyException notFound(String slug, int version) {
    return PolicyException.versionNotFound("%s v%d not found".formatted(slug, version));
  }

  /** 제약 위반을 계약 슬러그로 — 판별은 제약 이름이다. 모르는 제약은 그대로 던져 500으로 드러낸다(SPEC §8). */
  private static RuntimeException asContractFailure(
      DataIntegrityViolationException exception, String slug) {
    String message = String.valueOf(exception.getMostSpecificCause().getMessage());
    if (message.contains(OPEN_DRAFT_UNIQUE)) {
      return PolicyException.draftExists(slug + " already has an open draft");
    }
    return exception;
  }
}
