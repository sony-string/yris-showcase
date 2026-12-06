package com.yris.admin.review.service;

import com.yris.admin.common.contract.SourceFactScope;
import com.yris.admin.common.contract.SourceFactScope.Action;
import com.yris.admin.common.contract.SourceFactScope.Scope;
import com.yris.admin.crossdb.guidegen.entity.AnimeJobProgressView;
import com.yris.admin.crossdb.guidegen.entity.DeltaFieldRuleView;
import com.yris.admin.crossdb.guidegen.repository.AnimeJobProgressViewRepository;
import com.yris.admin.crossdb.guidegen.repository.ContractFunctionSql;
import com.yris.admin.crossdb.guidegen.repository.DeltaFactViewRepository;
import com.yris.admin.crossdb.guidegen.repository.DeltaFactViewRepository.FactTargetRow;
import com.yris.admin.crossdb.guidegen.repository.DeltaFactViewRepository.OpenSourceFactCommandRow;
import com.yris.admin.crossdb.guidegen.repository.DeltaFactViewRepository.SubjectFactRow;
import com.yris.admin.overview.service.TargetLabelAssembler;
import com.yris.admin.overview.service.TargetLabelAssembler.LabelSource;
import com.yris.admin.review.dto.interdomain.command.CorrectFactCommand;
import com.yris.admin.review.dto.interdomain.command.CorrectFactCommand.FactRef;
import com.yris.admin.review.dto.interdomain.command.CorrectFactCommand.Item;
import com.yris.admin.review.dto.interdomain.command.RemoveFactCommand;
import com.yris.admin.review.dto.interdomain.result.FactCommandResult;
import com.yris.admin.review.dto.interdomain.result.FactCommandResult.Replaced;
import com.yris.admin.review.exception.ReviewException;
import com.yris.admin.review.service.ReviewContractGateway.FactCancellation;
import com.yris.admin.review.service.ReviewContractGateway.FactCommandDraft;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.NullNode;

/**
 * 사실 목록 쓰기 — 원천 사실 고치기·지우기를 값 교정 명령으로 적재한다.
 *
 * <p><strong>한 요청 = 파이프라인 저장소 트랜잭션 하나.</strong> 사실 다시 읽기·검사·겹친 대기 명령 취소·새 명령 적재가 함께 묶여, 하나라도 실패하면
 * 아무것도 남지 않는다. 화면은 저장이 «전부 아니면 전무»라고 보고 결과를 그린다. 같은 논리 DB 안의 계약 함수 여럿이라 이 묶음이 허용된다.
 *
 * <p><strong>검사는 단계 순서대로 모든 항목에 건다.</strong> 형식 → 사실 다시 읽기 → 읽기 전용·같은 키 → 경로·지문 → 안 바뀐 필드 빼기 → 필드
 * 규칙 → 한글 → 항목 삭제 하한. 화면도 같은 순서로 먼저 막으므로, 어긋나는 첫 단계의 오류가 화면의 판단과 같아야 한다.
 *
 * <p><strong>보낸 값은 최종 값이다.</strong> 화면은 대기 값까지 합친 폼 전체를 보내고, 서버는 지금 활성 값과 같은 필드를 뺀다. 남는 필드가 없으면
 * 되돌림이라 명령을 적재하지 않되, 그 항목과 겹치는 대기 명령은 취소한다 — 대기 값을 지금 값으로 되돌린 저장이 그 대기 명령을 거두는 길이다. 서버는 대기 명령과 값을
 * 합치지 않는다.
 *
 * <p><strong>겹치는 대기 명령은 교체한다.</strong> 겹침 판정은 목록의 대기 표시와 같은 공용 판정이다. 겹친 명령은 한 번씩만 취소하고, 그 수를 각 명령의
 * 머리말에 적는다. 잠그지 않는다 — 동시에 저장한 두 번째 명령은 소화 때 낡은 지문으로 «소화 실패»로 드러나고 취소로 정리한다.
 */
@Service
@Transactional("guideGenTransactionManager")
public class FactCommandService {

  /** 사유 상한 — 명령 적재·취소와 같은 규칙이다. */
  private static final int REASON_MAX_LENGTH = 1_000;

  /** 원소 전체 지문 — 64자 소문자 16진. */
  private static final Pattern DIGEST = Pattern.compile("^[0-9a-f]{64}$");

  /** 겹친 대기 명령을 새 명령으로 바꿀 때의 취소 사유. */
  static final String REPLACE_REASON = "사실 목록에서 같은 범위의 새 명령으로 교체";

  /** 대기 값을 지금 값으로 되돌려 대기 명령만 거둘 때의 취소 사유. */
  static final String REVERT_REASON = "사실 목록에서 지금 값으로 되돌림";

  private static final String UNIT_ITEM = "item";
  private static final String UNIT_FACT = "fact";
  private static final String UNIT_SUBJECT = "subject";
  private static final Set<String> UNITS = Set.of(UNIT_ITEM, UNIT_FACT, UNIT_SUBJECT);

  /**
   * 교정값의 계약 키 — 바꿀 값 안에 와이어·계약 어느 표기로 와도 거절한다.
   *
   * <p>교정값의 축(접기 키·회차·경로·지문·삭제)은 서버가 다시 읽은 사실에서 채운다. 바꿀 값 안에 섞여 오면 계약이 그 키를 교정값 축으로 읽을 수 있다.
   */
  private static final Set<String> CONTRACT_KEYS =
      Set.of(
          "fold_key",
          "foldKey",
          "corrected_fields",
          "correctedFields",
          "episode_ordinal",
          "episodeOrdinal",
          "fact_path",
          "factPath",
          "item_digest",
          "itemDigest",
          "remove",
          "view_path",
          "viewPath");

  private static final String CONTRACT_FOLD_KEY = "fold_key";
  private static final String CONTRACT_CORRECTED_FIELDS = "corrected_fields";
  private static final String CONTRACT_EPISODE_ORDINAL = "episode_ordinal";
  private static final String CONTRACT_FACT_PATH = "fact_path";
  private static final String CONTRACT_ITEM_DIGEST = "item_digest";
  private static final String CONTRACT_REMOVE = "remove";

  private final DeltaFactViewRepository deltaFactViewRepository;
  private final AnimeJobProgressViewRepository animeJobProgressViewRepository;
  private final ReviewContractGateway contractGateway;
  private final TargetLabelAssembler targetLabelAssembler;
  private final ObjectMapper objectMapper;

  public FactCommandService(
      DeltaFactViewRepository deltaFactViewRepository,
      AnimeJobProgressViewRepository animeJobProgressViewRepository,
      ReviewContractGateway contractGateway,
      TargetLabelAssembler targetLabelAssembler,
      ObjectMapper objectMapper) {
    this.deltaFactViewRepository = deltaFactViewRepository;
    this.animeJobProgressViewRepository = animeJobProgressViewRepository;
    this.contractGateway = contractGateway;
    this.targetLabelAssembler = targetLabelAssembler;
    this.objectMapper = objectMapper;
  }

  /**
   * 고친다 — 바뀐 항목마다 명령 하나.
   *
   * @throws ReviewException 형식 400 {@code invalid-request} · 사실·경로 없음·지문 다름 404 {@code
   *     fact-not-found} · 같은 키 둘 409 {@code fact-ambiguous} · 읽기 전용·규칙 밖 400 {@code
   *     field-not-editable} · 한글 400 {@code invalid-request} · 계약 장애 502
   */
  public FactCommandResult correct(CorrectFactCommand command) {
    FactRef ref = requireFact(command.fact());
    List<Item> items = requireItems(command.items());
    String reason = optionalReason(command.reason());

    LoadedFact fact = reread(command.animeId(), ref);
    requireSingleWritable(fact);
    for (Item item : items) {
      requireCurrentDigest(fact, item.path(), item.digest());
    }

    // 규칙은 안 바뀐 필드 빼기 전에 읽는다 — 원소에 없던 필드의 «빈 값»이 무엇인지 값 종류가 정한다.
    List<DeltaFieldRuleView> rules = deltaFactViewRepository.findByBlockType(ref.block());
    List<PlannedItem> planned = new ArrayList<>();
    for (Item item : items) {
      planned.add(strip(fact, item, rules));
    }
    for (PlannedItem item : planned) {
      FactFieldValidator.validate(rules, item.path(), item.next());
    }
    for (PlannedItem item : planned) {
      SourceValueRules.requireNoHangul(item.raw(), "items[%s].fields".formatted(item.path()));
    }

    Set<String> group = subjectGroup(command.animeId(), fact);
    List<OpenCommand> open = openCommands(command.animeId());
    String targetKey = targetKey(command.animeId(), ref.episode(), ref.block());
    List<Write> writes = new ArrayList<>();
    for (PlannedItem item : planned) {
      Map<String, Object> correction = new LinkedHashMap<>();
      correction.put(CONTRACT_FOLD_KEY, ref.foldKey());
      correction.put(CONTRACT_CORRECTED_FIELDS, item.raw());
      correction.put(CONTRACT_EPISODE_ORDINAL, ref.episode());
      if (!item.path().isEmpty()) {
        correction.put(CONTRACT_FACT_PATH, item.path());
        correction.put(CONTRACT_ITEM_DIGEST, item.digest());
      }
      SourceFactScope scope = scopeOf(targetKey, correction);
      List<OpenCommand> overlapping = overlapping(scope, open, group, fact);
      String header =
          FactCommandSummary.correction(
              objectMapper,
              subject(fact, ref),
              item.path(),
              item.current(),
              item.next(),
              overlapping.size(),
              reason);
      writes.add(
          new Write(
              item.next().isEmpty()
                  ? null
                  : new FactCommandDraft(
                      targetKey, objectMapper.writeValueAsString(correction), header),
              overlapping));
    }
    return submit(writes, command.actorName());
  }

  /**
   * 지운다 — 단위에 맞는 삭제 명령 하나.
   *
   * @throws ReviewException 형식·재개전 접미 키 400 {@code invalid-request} · 사실·경로 없음·지문 다름 404 · 같은 키 둘
   *     409(대상 전체 제외) · 읽기 전용 400 {@code field-not-editable} · 하한 409 {@code
   *     item-removal-below-bound} · 계약 장애 502
   */
  public FactCommandResult remove(RemoveFactCommand command) {
    String unit = requireUnit(command.unit());
    FactRef ref = requireFact(command.fact());
    if (!FactPolicy.plainKey(ref.foldKey())) {
      throw ReviewException.invalidRequest(
          "fact.foldKey %s is a re-engagement key — it cannot be removed".formatted(ref.foldKey()));
    }
    String itemPath = requireRemovalItem(unit, command.itemPath(), command.itemDigest());
    String reason = requiredReason(command.reason());

    LoadedFact fact = reread(command.animeId(), ref);
    List<SubjectFactRow> subjectFacts =
        deltaFactViewRepository.findSubjectFacts(
            command.animeId(), ref.block(), fact.row().getCanonicalFoldKey());
    if (UNIT_SUBJECT.equals(unit)) {
      if (fact.row().getReadOnly() || subjectFacts.stream().anyMatch(SubjectFactRow::getReadOnly)) {
        throw ReviewException.fieldNotEditable(
            "subject %s holds read-only facts — it cannot be removed from the fact list"
                .formatted(fact.row().getCanonicalFoldKey()));
      }
    } else {
      requireSingleWritable(fact);
    }
    if (UNIT_ITEM.equals(unit)) {
      requireCurrentDigest(fact, itemPath, command.itemDigest());
    }

    Set<String> group = groupKeys(fact, subjectFacts);
    List<OpenCommand> open = openCommands(command.animeId());
    Map<String, Object> correction = new LinkedHashMap<>();
    correction.put(CONTRACT_FOLD_KEY, ref.foldKey());
    correction.put(CONTRACT_REMOVE, true);
    String targetKey;
    int boundary = ref.episode();
    if (UNIT_SUBJECT.equals(unit)) {
      boundary = subjectBoundary(command.animeId(), ref.episode(), subjectFacts);
      targetKey = targetKey(command.animeId(), boundary, ref.block());
    } else {
      targetKey = targetKey(command.animeId(), ref.episode(), ref.block());
      correction.put(CONTRACT_EPISODE_ORDINAL, ref.episode());
      if (UNIT_ITEM.equals(unit)) {
        correction.put(CONTRACT_FACT_PATH, itemPath);
        correction.put(CONTRACT_ITEM_DIGEST, command.itemDigest());
      }
    }
    SourceFactScope scope = scopeOf(targetKey, correction);
    List<OpenCommand> overlapping = overlapping(scope, open, group, fact);
    if (UNIT_ITEM.equals(unit)) {
      requireAboveBound(fact, itemPath, open, overlapping);
    }

    FactCommandSummary.Subject subject = subject(fact, ref);
    String header =
        switch (unit) {
          case UNIT_ITEM ->
              FactCommandSummary.itemRemoval(subject, itemPath, overlapping.size(), reason);
          case UNIT_FACT -> FactCommandSummary.factRemoval(subject, overlapping.size(), reason);
          default ->
              FactCommandSummary.subjectRemoval(subject, boundary, overlapping.size(), reason);
        };
    return submit(
        List.of(
            new Write(
                new FactCommandDraft(
                    targetKey, objectMapper.writeValueAsString(correction), header),
                overlapping)),
        command.actorName());
  }

  /** 겹친 대기 명령을 한 번씩 취소하고(적재가 있는 겹침이면 교체 사유) 새 명령을 적재한다. */
  private FactCommandResult submit(List<Write> writes, String actorName) {
    Map<UUID, OpenCommand> union = new LinkedHashMap<>();
    Set<UUID> replacedByNew = new HashSet<>();
    for (Write write : writes) {
      for (OpenCommand command : write.overlapping()) {
        union.putIfAbsent(command.row().getCommandId(), command);
        if (write.draft() != null) {
          replacedByNew.add(command.row().getCommandId());
        }
      }
    }
    // 적재 시각순으로 취소한다 — 겹침을 모은 순서가 항목 순이라 그대로 두면 실행마다 취소 순서가 요청 모양을 따른다.
    List<OpenCommand> ordered =
        union.values().stream().sorted(Comparator.comparingInt(OpenCommand::order)).toList();
    List<FactCancellation> cancellations =
        ordered.stream()
            .map(
                command ->
                    new FactCancellation(
                        command.row().getCommandId(),
                        replacedByNew.contains(command.row().getCommandId())
                            ? REPLACE_REASON
                            : REVERT_REASON))
            .toList();
    List<FactCommandDraft> drafts =
        writes.stream().map(Write::draft).filter(Objects::nonNull).toList();

    List<UUID> commandIds = contractGateway.submitFactCommands(cancellations, drafts, actorName);
    return new FactCommandResult(
        commandIds,
        ordered.stream()
            .map(
                command ->
                    new Replaced(
                        command.row().getCommandId(),
                        command.row().getActorName(),
                        command.row().getCreatedAt(),
                        actorName.equals(command.row().getActorName()),
                        targetLabelAssembler.assemble(
                            new LabelSource(
                                ContractFunctionSql.DELTA_CORRECT,
                                command.row().getTargetKey(),
                                command.row().getCorrection(),
                                null,
                                null,
                                null))))
            .toList());
  }

  /** 단계 1 — 사실 지목의 형식. */
  private static FactRef requireFact(FactRef fact) {
    if (fact == null) {
      throw ReviewException.invalidRequest("fact is required");
    }
    if (fact.episode() == null || fact.episode() < 1) {
      throw ReviewException.invalidRequest("fact.episode must be at least 1: " + fact.episode());
    }
    if (fact.ordinal() == null || fact.ordinal() < 1) {
      throw ReviewException.invalidRequest("fact.ordinal must be at least 1: " + fact.ordinal());
    }
    if (fact.block() == null || fact.block().isBlank()) {
      throw ReviewException.invalidRequest("fact.block is required");
    }
    if (fact.foldKey() == null || fact.foldKey().isBlank()) {
      throw ReviewException.invalidRequest("fact.foldKey is required");
    }
    return fact;
  }

  /** 단계 1 — 항목 목록의 형식: 비지 않음·경로 중복 없음·바꿀 값은 비지 않은 객체·지문은 경로가 있을 때만. */
  private static List<Item> requireItems(List<Item> items) {
    if (items == null || items.isEmpty()) {
      throw ReviewException.invalidRequest("items must not be empty");
    }
    Set<String> paths = new HashSet<>();
    for (Item item : items) {
      if (item == null || item.path() == null) {
        throw ReviewException.invalidRequest(
            "items[].path is required (empty string for the fact itself)");
      }
      if (!paths.add(item.path())) {
        throw ReviewException.invalidRequest("items[].path must not repeat: " + item.path());
      }
      if (item.fields() == null || item.fields().isEmpty()) {
        throw ReviewException.invalidRequest(
            "items[%s].fields must be a non-empty object".formatted(item.path()));
      }
      for (String field : item.fields().keySet()) {
        if (field == null || field.isBlank() || CONTRACT_KEYS.contains(field)) {
          throw ReviewException.invalidRequest(
              "items[%s].fields must not carry contract keys: %s".formatted(item.path(), field));
        }
      }
      if (item.path().isEmpty()) {
        if (item.digest() != null) {
          throw ReviewException.invalidRequest(
              "items[].digest must be omitted for the fact itself (empty path)");
        }
      } else if (item.digest() == null || !DIGEST.matcher(item.digest()).matches()) {
        throw ReviewException.invalidRequest(
            "items[%s].digest must be 64 lowercase hex characters".formatted(item.path()));
      }
    }
    return items;
  }

  private static String requireUnit(String unit) {
    if (unit == null || !UNITS.contains(unit)) {
      throw ReviewException.invalidRequest("unit must be one of [item, fact, subject]: " + unit);
    }
    return unit;
  }

  /** 단계 1 — 항목 삭제만 경로·지문을 받는다. 경로 끝 마디는 배열 번호다(계약 형태 검사와 같은 선). */
  private static String requireRemovalItem(String unit, String itemPath, String itemDigest) {
    if (!UNIT_ITEM.equals(unit)) {
      if (itemPath != null || itemDigest != null) {
        throw ReviewException.invalidRequest(
            "itemPath and itemDigest belong to unit item only: " + unit);
      }
      return null;
    }
    if (itemPath == null || itemPath.isBlank()) {
      throw ReviewException.invalidRequest("itemPath is required for unit item");
    }
    String last = itemPath.substring(itemPath.lastIndexOf('.') + 1);
    if (last.isEmpty() || !last.chars().allMatch(Character::isDigit)) {
      throw ReviewException.invalidRequest("itemPath must end with an array index: " + itemPath);
    }
    if (itemDigest == null || !DIGEST.matcher(itemDigest).matches()) {
      throw ReviewException.invalidRequest("itemDigest must be 64 lowercase hex characters");
    }
    return itemPath;
  }

  private static String optionalReason(String reason) {
    if (reason == null || reason.isBlank()) {
      return null;
    }
    String trimmed = reason.trim();
    if (trimmed.length() > REASON_MAX_LENGTH) {
      throw ReviewException.invalidRequest(
          "reason must be at most %d characters".formatted(REASON_MAX_LENGTH));
    }
    return trimmed;
  }

  private static String requiredReason(String reason) {
    String trimmed = optionalReason(reason);
    if (trimmed == null) {
      throw ReviewException.invalidRequest("reason is required to remove a fact");
    }
    return trimmed;
  }

  /** 단계 2 — 회차·블록·저장 키·순번으로 활성 사실 한 행을 다시 읽는다. */
  private LoadedFact reread(long animeId, FactRef ref) {
    FactTargetRow row =
        deltaFactViewRepository
            .findFactTargets(animeId, ref.episode(), ref.block(), ref.foldKey())
            .stream()
            .filter(candidate -> candidate.getFactOrdinal() == ref.ordinal())
            .findFirst()
            .orElseThrow(
                () ->
                    ReviewException.factNotFound(
                        "no active fact %d:%s:%s#%d"
                            .formatted(ref.episode(), ref.block(), ref.foldKey(), ref.ordinal())));
    return new LoadedFact(
        row,
        row.getPayload() == null ? NullNode.getInstance() : objectMapper.readTree(row.getPayload()),
        FactListReader.fullDigests(objectMapper, row.getItemDigests()));
  }

  /** 단계 3 — 읽기 전용이 아니고 그 회차에 같은 키가 하나뿐이어야 회차·항목 단위를 연다. */
  private static void requireSingleWritable(LoadedFact fact) {
    if (fact.row().getReadOnly()) {
      throw ReviewException.fieldNotEditable(
          "fact %s is read-only — collected values are corrected at their source"
              .formatted(fact.row().getFoldKey()));
    }
    if (fact.row().getSameKeyCount() > 1) {
      throw ReviewException.factAmbiguous(
          "episode %d holds %d facts with key %s — only the whole subject can be removed"
              .formatted(
                  fact.row().getEpisodeOrdinal(),
                  fact.row().getSameKeyCount(),
                  fact.row().getFoldKey()));
    }
  }

  /** 단계 4 — 경로가 지금 사실에 있고 원소 지문이 화면이 본 것과 같아야 한다. 사실 자체(빈 경로)는 지문이 없다. */
  private static void requireCurrentDigest(LoadedFact fact, String path, String digest) {
    if (path.isEmpty()) {
      return;
    }
    String current = fact.digests().get(path);
    if (current == null || !current.equals(digest)) {
      throw ReviewException.factNotFound(
          "item %s of fact %s %s — reload the fact list"
              .formatted(
                  path,
                  fact.row().getFoldKey(),
                  current == null ? "no longer exists" : "has changed"));
    }
  }

  /**
   * 단계 4b — 보낸 필드 중 지금 원소의 같은 필드와 JSON으로 같은 것을 뺀다.
   *
   * <p>원소에 없는 필드에 그 값 종류의 빈 값(글 {@code ""}·목록 {@code []}·{@code null})을 보낸 것도 안 바뀐 것이다. 화면은 없는 필드를
   * 빈 값으로 그리고 그 값으로 되돌림을 판정한다 — 서버가 빈 값을 새 값으로 읽으면 선택 칸을 비운 되돌림이 새 명령이 되어 대기 명령을 «교체»로 취소한다.
   */
  private PlannedItem strip(LoadedFact fact, Item item, List<DeltaFieldRuleView> rules) {
    String itemPath = FactItemBounds.schemaPath(item.path());
    JsonNode element = elementAt(fact.payload(), item.path());
    Map<String, Object> raw = new LinkedHashMap<>();
    Map<String, JsonNode> next = new LinkedHashMap<>();
    Map<String, JsonNode> current = new LinkedHashMap<>();
    item.fields()
        .forEach(
            (field, value) -> {
              JsonNode sent =
                  value == null ? NullNode.getInstance() : objectMapper.valueToTree(value);
              JsonNode now = element == null ? null : element.get(field);
              boolean unchanged =
                  now == null
                      ? emptyOfItsKind(sent, valueKind(rules, itemPath, field))
                      : sent.equals(now);
              if (!unchanged) {
                raw.put(field, value);
                next.put(field, sent);
                if (now != null) {
                  current.put(field, now);
                }
              }
            });
    return new PlannedItem(item.path(), item.digest(), raw, next, current);
  }

  /** 그 필드의 값 종류 — 규칙이 없으면 {@code null}(필드 규칙 단계가 거절한다). */
  private static String valueKind(List<DeltaFieldRuleView> rules, String itemPath, String field) {
    return rules.stream()
        .filter(rule -> rule.getItemPath().equals(itemPath) && rule.getField().equals(field))
        .map(DeltaFieldRuleView::getValueKind)
        .findFirst()
        .orElse(null);
  }

  /** 없는 필드와 같은 값인가 — {@code null}은 어느 종류든, 빈 글은 글 칸, 빈 배열은 목록 칸에서. */
  private static boolean emptyOfItsKind(JsonNode sent, String valueKind) {
    if (sent.isNull()) {
      return true;
    }
    if (valueKind == null) {
      return false;
    }
    return switch (valueKind) {
      case "text" -> sent.isString() && sent.stringValue().isEmpty();
      case "text_list", "closed_many" -> sent.isArray() && sent.isEmpty();
      default -> false;
    };
  }

  /** 단계 7 — 지우면 실효 원소 수가 하한 아래로 내려가는 원소면 거절한다. 이 요청이 거두는 대기 삭제는 세지 않는다. */
  private void requireAboveBound(
      LoadedFact fact, String itemPath, List<OpenCommand> open, List<OpenCommand> overlapping) {
    List<FactItemBounds.Bound> bounds =
        deltaFactViewRepository.findByBlockType(fact.row().getBlock()).stream()
            .filter(rule -> FactPolicy.ITEM_ARRAY.equals(rule.getValueKind()))
            .filter(rule -> rule.getMinItems() != null && rule.getMinItems() >= 1)
            .map(
                rule ->
                    new FactItemBounds.Bound(
                        rule.getItemPath(), rule.getField(), rule.getMinItems()))
            .toList();
    Set<UUID> withdrawn = new HashSet<>();
    overlapping.forEach(command -> withdrawn.add(command.row().getCommandId()));
    List<SourceFactScope> pendingRemovals =
        open.stream()
            .filter(command -> !withdrawn.contains(command.row().getCommandId()))
            .map(OpenCommand::scope)
            .filter(scope -> scope.scope() == Scope.ITEM && scope.action() == Action.REMOVE)
            .filter(scope -> fact.row().getBlock().equals(scope.blockType()))
            .filter(scope -> fact.row().getFoldKey().equals(scope.foldKey()))
            .filter(
                scope ->
                    Integer.valueOf(fact.row().getEpisodeOrdinal()).equals(scope.episodeOrdinal()))
            .toList();
    Set<String> blocked =
        FactItemBounds.nonRemovable(fact.payload(), fact.digests(), bounds, pendingRemovals);
    if (blocked.contains(itemPath)) {
      throw ReviewException.itemRemovalBelowBound(
          "removing %s would leave fewer items than the block requires".formatted(itemPath),
          List.copyOf(blocked));
    }
  }

  /** 대표 묶음의 저장 키 — 대표 키 자신과 같은 블록·대표 키의 활성 사실 키 전부. */
  private Set<String> subjectGroup(long animeId, LoadedFact fact) {
    return groupKeys(
        fact,
        deltaFactViewRepository.findSubjectFacts(
            animeId, fact.row().getBlock(), fact.row().getCanonicalFoldKey()));
  }

  private static Set<String> groupKeys(LoadedFact fact, List<SubjectFactRow> subjectFacts) {
    Set<String> group = new LinkedHashSet<>();
    group.add(fact.row().getCanonicalFoldKey());
    group.add(fact.row().getFoldKey());
    subjectFacts.forEach(row -> group.add(row.getFoldKey()));
    return group;
  }

  /** 대상 전체 삭제의 경계 — 진행 회차와 대표 묶음의 마지막 활성 회차 중 큰 쪽(뒤 회차에서 다시 쓰인 사실이 남지 않게). */
  private int subjectBoundary(long animeId, int episode, List<SubjectFactRow> subjectFacts) {
    int boundary = episode;
    for (SubjectFactRow row : subjectFacts) {
      boundary = Math.max(boundary, row.getEpisodeOrdinal());
    }
    Integer progressedThrough =
        animeJobProgressViewRepository
            .findById(animeId)
            .map(AnimeJobProgressView::getProgressedThrough)
            .orElse(null);
    return progressedThrough == null ? boundary : Math.max(boundary, progressedThrough);
  }

  private List<OpenCommand> openCommands(long animeId) {
    List<OpenCommand> open = new ArrayList<>();
    List<OpenSourceFactCommandRow> rows =
        deltaFactViewRepository.findOpenSourceFactCommands(animeId);
    for (int index = 0; index < rows.size(); index++) {
      OpenSourceFactCommandRow row = rows.get(index);
      int order = index;
      SourceFactScope.parse(
              objectMapper,
              ContractFunctionSql.DELTA_CORRECT,
              row.getTargetKey(),
              row.getCorrection())
          .ifPresent(scope -> open.add(new OpenCommand(row, scope, order)));
    }
    return open;
  }

  private static List<OpenCommand> overlapping(
      SourceFactScope scope, List<OpenCommand> open, Set<String> group, LoadedFact fact) {
    Set<String> ambiguous = fact.ambiguousDigests();
    return open.stream()
        .filter(
            command ->
                scope.overlaps(
                    command.scope(),
                    group.contains(scope.foldKey()) && group.contains(command.scope().foldKey()),
                    ambiguous))
        .toList();
  }

  /** 새 명령의 범위 — 대기 명령과 같은 파서로 읽어야 겹침 판정이 한 벌이다. */
  private SourceFactScope scopeOf(String targetKey, Map<String, Object> correction) {
    return SourceFactScope.parse(
            objectMapper.readTree(targetKey), objectMapper.valueToTree(correction))
        .orElseThrow();
  }

  /** 계약 대상 키 — 사실은 원어로 저장되므로 원어 뷰를 가리킨다. */
  private String targetKey(long animeId, int boundary, String block) {
    Map<String, Object> key = new LinkedHashMap<>();
    key.put("anime_id", animeId);
    key.put("boundary_n", boundary);
    key.put("lang", ApprovalPolicy.SOURCE_LANG);
    key.put("block_type", block);
    return objectMapper.writeValueAsString(key);
  }

  private FactCommandSummary.Subject subject(LoadedFact fact, FactRef ref) {
    return new FactCommandSummary.Subject(
        ref.episode(),
        targetLabelAssembler.blockName(ref.block()),
        ref.foldKey(),
        fact.row().getSubjectLabel());
  }

  /** 사실 안 경로의 원소 — 숫자 마디는 배열 번호다. 없으면 {@code null}. */
  private static JsonNode elementAt(JsonNode payload, String path) {
    JsonNode node = payload;
    if (path.isEmpty()) {
      return node;
    }
    for (String segment : path.split("\\.")) {
      if (node == null) {
        return null;
      }
      node =
          node.isArray() && !segment.isEmpty() && segment.chars().allMatch(Character::isDigit)
              ? node.get(Integer.parseInt(segment))
              : node.get(segment);
    }
    return node;
  }

  /** 다시 읽은 사실 — 행·본문·항목 경로별 전체 지문. */
  private record LoadedFact(FactTargetRow row, JsonNode payload, Map<String, String> digests) {

    /** 둘 이상의 원소가 가진 지문 — 같은 값의 원소가 한 배열에 여럿이면 지문으로 원소를 가를 수 없다. */
    Set<String> ambiguousDigests() {
      Set<String> seen = new HashSet<>();
      Set<String> repeated = new HashSet<>();
      for (String digest : digests.values()) {
        if (!seen.add(digest)) {
          repeated.add(digest);
        }
      }
      return repeated;
    }
  }

  /**
   * 고칠 항목 하나 — 안 바뀐 필드를 뺀 뒤.
   *
   * @param raw 남은 필드의 보낸 원문 — 교정값에 그대로 싣는다
   * @param next 남은 필드의 새 값
   * @param current 남은 필드의 지금 값(없던 필드는 빠진다)
   */
  private record PlannedItem(
      String path,
      String digest,
      Map<String, Object> raw,
      Map<String, JsonNode> next,
      Map<String, JsonNode> current) {}

  /** 열린 원천 사실 명령 하나 — 행·범위·적재 시각순 자리. */
  private record OpenCommand(OpenSourceFactCommandRow row, SourceFactScope scope, int order) {}

  /** 항목 하나의 쓰기 — 적재할 명령(되돌림이면 {@code null})과 겹친 대기 명령. */
  private record Write(FactCommandDraft draft, List<OpenCommand> overlapping) {}
}
