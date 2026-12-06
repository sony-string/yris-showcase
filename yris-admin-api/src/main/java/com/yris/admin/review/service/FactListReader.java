package com.yris.admin.review.service;

import com.yris.admin.common.contract.SourceFactScope;
import com.yris.admin.common.contract.SourceFactScope.Action;
import com.yris.admin.common.contract.SourceFactScope.Scope;
import com.yris.admin.crossdb.guidegen.entity.DeltaFieldRuleView;
import com.yris.admin.crossdb.guidegen.repository.ContractFunctionSql;
import com.yris.admin.crossdb.guidegen.repository.DeltaFactViewRepository;
import com.yris.admin.crossdb.guidegen.repository.DeltaFactViewRepository.EntityNameRow;
import com.yris.admin.crossdb.guidegen.repository.DeltaFactViewRepository.FactDetailRow;
import com.yris.admin.crossdb.guidegen.repository.DeltaFactViewRepository.ListedSourceFactCommandRow;
import com.yris.admin.crossdb.guidegen.repository.DeltaFactViewRepository.RequiredBlockFactRow;
import com.yris.admin.crossdb.guidegen.repository.DeltaFactViewRepository.SubjectPageRow;
import com.yris.admin.crossdb.guidegen.repository.DeltaFactViewRepository.UnknownUseViewRow;
import com.yris.admin.crossdb.guidegen.repository.DeltaFactViewRepository.UsageSummaryRow;
import com.yris.admin.review.dto.interdomain.query.FactListQuery;
import com.yris.admin.review.dto.interdomain.result.FactListResult;
import com.yris.admin.review.dto.interdomain.result.FactListResult.DigestFailure;
import com.yris.admin.review.dto.interdomain.result.FactListResult.EntityName;
import com.yris.admin.review.dto.interdomain.result.FactListResult.Fact;
import com.yris.admin.review.dto.interdomain.result.FactListResult.Origin;
import com.yris.admin.review.dto.interdomain.result.FactListResult.PendingCommand;
import com.yris.admin.review.dto.interdomain.result.FactListResult.Removable;
import com.yris.admin.review.dto.interdomain.result.FactListResult.RequiredBlockCount;
import com.yris.admin.review.dto.interdomain.result.FactListResult.Risk;
import com.yris.admin.review.dto.interdomain.result.FactListResult.Subject;
import com.yris.admin.review.dto.interdomain.result.FactListResult.Summary;
import com.yris.admin.review.dto.interdomain.result.FactListResult.Usage;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * 사실 목록 한 쪽을 읽는 자리 — 쪽마다 <strong>고정 문장 아홉</strong>이다(빈 쪽이면 둘).
 *
 * <p>거름·대상 묶기·정렬·쪽 끊기와 읽기 전용 수 세기는 SQL이 하고, 서버는 고른 쪽의 대상만 받는다. 그 쪽에 든 대상으로만 상세·사용처·이름·대기 명령·하한
 * 규칙·필수 블록 수를 읽는다 — 작품 전체 사실 행을 쪽마다 서버로 가져오면 큰 작품에서 행 수만큼 전송·변환 비용이 든다. 목록 파라미터는 배열 하나로 넘겨 쪽 크기가 문장
 * 수를 바꾸지 않는다 — 사실마다 묻는 조회가 하나라도 끼면 쪽 크기 50에서 수백 번 왕복한다.
 *
 * <p>거름(회차·블록·위험)은 사실을 거르고 남은 사실로 대상을 묶는다. 대상 고르기는 저장 키나 대표 키가 맞는 대상을 통째로 남긴다. 순서는 {@link
 * FactSubjectOrder}와 같고 커서는 그 자리를 그대로 싼다 — 배포 전에 받은 커서도 이어진다.
 *
 * <p>여러 문장을 <strong>한 읽기 트랜잭션</strong>에서 낸다. 격리 수준은 따로 두지 않는다 — 문장 사이에 끼는 어긋남(그사이 적재된 명령 등)은 다음 조회가
 * 바로잡는다.
 */
@Service
@Transactional(transactionManager = "guideGenTransactionManager", readOnly = true)
public class FactListReader {

  /** 계약 블록 순서 배열 리터럴 — 대상 쪽 조회가 블록 자리를 이 배열에서 찾는다. */
  private static final String BLOCK_ORDER = PgArrayLiteral.text(BlockTypeOrder.contractOrder());

  private final DeltaFactViewRepository deltaFactViewRepository;
  private final ObjectMapper objectMapper;

  public FactListReader(
      DeltaFactViewRepository deltaFactViewRepository, ObjectMapper objectMapper) {
    this.deltaFactViewRepository = deltaFactViewRepository;
    this.objectMapper = objectMapper;
  }

  /**
   * 한 쪽.
   *
   * @throws com.yris.admin.review.exception.ReviewException 파라미터 형식 위반이면 {@code invalid-query}
   */
  public FactListResult list(FactListQuery query) {
    long animeId = FactQueryParams.animeId(query.animeId());
    Integer episode = FactQueryParams.optionalPositive(query.episode(), "episode");
    String block = FactQueryParams.optionalText(query.block(), "block");
    List<String> subjects = FactQueryParams.subjects(query.subjects());
    String risk = FactQueryParams.risk(query.risk());
    int size = FactQueryParams.size(query.size());
    FactSubjectOrder after = FactCursor.decode(objectMapper, query.cursor());

    List<PageSubject> ordered =
        deltaFactViewRepository
            .findSubjectPage(
                animeId,
                episode,
                block,
                risk,
                subjects.isEmpty() ? null : PgArrayLiteral.text(subjects),
                BLOCK_ORDER,
                after == null ? null : after.riskTier(),
                after == null ? null : after.firstEpisode(),
                after == null ? null : after.block(),
                after == null ? null : after.subjectKey(),
                size + 1)
            .stream()
            .map(this::pageSubject)
            .toList();
    long readOnlyHidden = deltaFactViewRepository.countReadOnlyFacts(animeId, episode, block, risk);
    if (ordered.isEmpty()) {
      return new FactListResult(
          List.of(), Map.of(), Map.of(), new Summary(0, 0, readOnlyHidden), null);
    }
    List<PageSubject> page = ordered.subList(0, Math.min(size, ordered.size()));
    String nextCursor =
        ordered.size() > size ? FactCursor.encode(objectMapper, page.getLast().order()) : null;

    PageMaterial material = readPage(animeId, episode, block, risk, page);
    return assemble(page, material, readOnlyHidden, nextCursor);
  }

  /** 대상 쪽 한 줄 → 대상. 저장 키는 사전순으로 정리한다. */
  private PageSubject pageSubject(SubjectPageRow row) {
    Set<String> foldKeys = new TreeSet<>();
    readJson(row.getFoldKeys()).forEach(key -> foldKeys.add(key.stringValue()));
    return new PageSubject(
        new SubjectId(row.getBlock(), row.getCanonicalFoldKey()),
        row.getRiskTier(),
        row.getFirstEpisode(),
        row.getSubjectLabel(),
        List.copyOf(foldKeys));
  }

  /**
   * 쪽에 든 대상의 상세 재료 — 문장 일곱.
   *
   * <p>재료 행은 조회 결과를 감싼 프록시라 값 하나를 꺼낼 때마다 비용이 든다. 여러 번 훑는 행은 여기서 값을 한 번씩 꺼내 레코드로 옮긴다.
   */
  private PageMaterial readPage(
      long animeId, Integer episode, String block, String risk, List<PageSubject> page) {
    Set<String> foldKeys = new TreeSet<>();
    Set<String> blocks = new TreeSet<>();
    List<String> subjectBlocks = new ArrayList<>(page.size());
    List<String> subjectKeys = new ArrayList<>(page.size());
    for (PageSubject subject : page) {
      foldKeys.addAll(subject.foldKeys());
      blocks.add(subject.id().block());
      subjectBlocks.add(subject.id().block());
      subjectKeys.add(subject.id().canonicalKey());
    }
    String foldKeyArray = PgArrayLiteral.text(foldKeys);
    List<FactRow> details =
        deltaFactViewRepository
            .findFactDetails(
                animeId,
                foldKeyArray,
                PgArrayLiteral.text(subjectBlocks),
                PgArrayLiteral.text(subjectKeys),
                episode,
                block,
                risk)
            .stream()
            .map(row -> FactRow.of(row, readJson(row.getPayload())))
            .toList();
    List<UsageSummaryRow> usage = deltaFactViewRepository.summarizeUsage(animeId, foldKeyArray);
    List<UnknownUseViewRow> unknown =
        deltaFactViewRepository.findUnknownUseViewsInBlocks(animeId, PgArrayLiteral.text(blocks));

    Set<String> entityIds = new TreeSet<>();
    for (PageSubject subject : page) {
      if (FactPolicy.ENTITY_KEY_BLOCKS.contains(subject.id().block())) {
        entityIds.add(subject.id().canonicalKey());
        entityIds.addAll(subject.foldKeys());
      }
    }
    Set<Integer> episodes = new TreeSet<>();
    for (FactRow row : details) {
      collectEntityRefs(row.payload(), entityIds);
      episodes.add(row.episodeOrdinal());
    }
    List<EntityNameRow> names =
        deltaFactViewRepository.findEntityNames(animeId, PgArrayLiteral.text(entityIds));
    List<CommandRow> commands =
        deltaFactViewRepository.findOpenSourceFactCommandsWithCanonical(animeId).stream()
            .map(CommandRow::of)
            .toList();
    Map<String, List<FactItemBounds.Bound>> bounds = new HashMap<>();
    for (DeltaFieldRuleView rule :
        deltaFactViewRepository.findByValueKindAndMinItemsGreaterThanEqual(
            FactPolicy.ITEM_ARRAY, 1)) {
      bounds
          .computeIfAbsent(rule.getBlockType(), ignored -> new ArrayList<>())
          .add(new FactItemBounds.Bound(rule.getItemPath(), rule.getField(), rule.getMinItems()));
    }
    List<RequiredRow> required =
        deltaFactViewRepository
            .countRequiredBlockFacts(
                animeId,
                PgArrayLiteral.text(FactPolicy.ALWAYS_PRESENT_BLOCKS),
                PgArrayLiteral.integers(episodes))
            .stream()
            .map(RequiredRow::of)
            .toList();
    return new PageMaterial(
        details, FactUsageIndex.of(usage, unknown), names, commands, bounds, required);
  }

  private FactListResult assemble(
      List<PageSubject> page, PageMaterial material, long readOnlyHidden, String nextCursor) {
    Map<String, EntityName> entityNames = new LinkedHashMap<>();
    for (EntityNameRow row : material.names()) {
      entityNames.put(row.getEntityId(), new EntityName(row.getSurfaceEn(), row.getDisplayKo()));
    }
    List<ParsedCommand> commands = parseCommands(material.commands());
    Map<String, String> canonicalByKey = canonicalByKey(commands);
    long failed =
        material.commands().stream().filter(row -> row.lastDigestFailure() != null).count();

    Map<SubjectId, List<Fact>> factsBySubject = new HashMap<>();
    for (FactRow row :
        material.details().stream()
            .sorted(
                Comparator.comparingInt(FactRow::episodeOrdinal)
                    .thenComparing(FactRow::foldKey)
                    .thenComparingInt(FactRow::factOrdinal))
            .toList()) {
      factsBySubject
          .computeIfAbsent(
              new SubjectId(row.block(), row.canonicalFoldKey()), id -> new ArrayList<>())
          .add(toFact(row, material, commands, canonicalByKey));
    }

    List<Subject> subjects = new ArrayList<>();
    for (PageSubject subject : page) {
      String labelKo =
          FactPolicy.ENTITY_KEY_BLOCKS.contains(subject.id().block())
              ? Optional.ofNullable(entityNames.get(subject.id().canonicalKey()))
                  .map(EntityName::ko)
                  .orElse(null)
              : null;
      subjects.add(
          new Subject(
              subject.id().block(),
              subject.id().canonicalKey(),
              subject.label(),
              labelKo,
              subject.foldKeys(),
              subject.hasRisk(),
              subject.firstEpisode(),
              factsBySubject.getOrDefault(subject.id(), List.of())));
    }
    return new FactListResult(
        subjects,
        entityNames,
        requiredBlockFacts(material.required(), commands, canonicalByKey),
        new Summary(material.commands().size(), failed, readOnlyHidden),
        nextCursor);
  }

  /**
   * 대기 명령의 저장 키 → 대표 키 — 명령 행에 실려 온 대표 키로 만든다.
   *
   * <p>거른 쪽의 사실로 만들면 그 회차에 없는 병합된 옛 키로 걸린 대상 전체 삭제가 대표 키를 찾지 못해 사실에 붙지 않는다. 명령 행의 대표 키는 작품 전체 활성
   * 사실에서 읽어 거름과 무관하다. 대표 키가 없는 명령은 넣지 않는다 — 저장 키 자신이 대표 키다.
   */
  private static Map<String, String> canonicalByKey(List<ParsedCommand> commands) {
    Map<String, String> canonicalByKey = new HashMap<>();
    for (ParsedCommand command : commands) {
      String canonical = command.row().canonicalFoldKey();
      if (canonical != null && command.scope().blockType() != null) {
        canonicalByKey.put(
            keyOf(command.scope().blockType(), command.scope().foldKey()), canonical);
      }
    }
    return canonicalByKey;
  }

  private Fact toFact(
      FactRow row,
      PageMaterial material,
      List<ParsedCommand> commands,
      Map<String, String> canonicalByKey) {
    JsonNode payload = row.payload();
    Map<String, String> itemDigests = fullDigests(objectMapper, row.itemDigests());
    boolean plainKey = FactPolicy.plainKey(row.foldKey());
    boolean single = row.sameKeyCount() == 1;

    List<ParsedCommand> attached =
        commands.stream()
            .filter(
                command ->
                    attaches(
                        command.scope(),
                        row.block(),
                        row.foldKey(),
                        row.canonicalFoldKey(),
                        row.episodeOrdinal(),
                        canonicalByKey))
            .toList();
    List<SourceFactScope> pendingItemRemovals =
        attached.stream()
            .map(ParsedCommand::scope)
            .filter(scope -> scope.scope() == Scope.ITEM && scope.action() == Action.REMOVE)
            .toList();
    List<FactItemBounds.Bound> bounds = material.bounds().getOrDefault(row.block(), List.of());

    return new Fact(
        row.episodeOrdinal(),
        row.foldKey(),
        row.factOrdinal(),
        row.sameKeyCount(),
        row.kind(),
        row.lane(),
        row.fillerArcId(),
        payload,
        itemDigests,
        new Origin(row.factOrigin(), row.originVersion(), row.extractedAt()),
        new Risk(
            row.riskState(),
            row.forwardBleed(),
            row.hallucination(),
            readJson(row.hallucinationClaims())),
        single && plainKey,
        new Removable(single && plainKey, single && plainKey, plainKey),
        List.copyOf(FactItemBounds.nonRemovable(payload, itemDigests, bounds, pendingItemRemovals)),
        usage(row, material),
        attached.stream().map(this::toPendingCommand).toList());
  }

  /** 사용처 요약 — (블록·저장 키·회차) 한 줄과 같은 블록·경계 ≥ 회차의 출처 미기록 뷰 수. */
  private Usage usage(FactRow row, PageMaterial material) {
    String block = row.block();
    int episode = row.episodeOrdinal();
    FactUsageIndex.Summary summary = material.usage().summary(block, row.foldKey(), episode);
    long unknownViews = material.usage().unknownViewCount(block, episode);
    if (summary == null) {
      return new Usage(0, null, List.of(), unknownViews);
    }
    List<String> useKinds = new ArrayList<>();
    readJson(summary.useKinds()).forEach(kind -> useKinds.add(kind.stringValue()));
    return new Usage(
        summary.viewCount(), summary.firstBoundary(), List.copyOf(useKinds), unknownViews);
  }

  /** 대기 명령이 그 사실에 붙는가 — 블록이 같고, 회차 사실·항목 범위는 저장 키·회차가 같을 때, 대상 전체는 같은 대표 묶음에서 경계가 대상 키 경계 이하일 때. */
  static boolean attaches(
      SourceFactScope command,
      String block,
      String foldKey,
      String canonicalKey,
      int episode,
      Map<String, String> canonicalByKey) {
    if (!block.equals(command.blockType())) {
      return false;
    }
    if (command.scope() == Scope.SUBJECT) {
      boolean sameGroup =
          command.foldKey().equals(foldKey)
              || canonicalByKey
                  .getOrDefault(keyOf(block, command.foldKey()), command.foldKey())
                  .equals(canonicalKey);
      return sameGroup && (command.targetBoundary() == null || episode <= command.targetBoundary());
    }
    return command.foldKey().equals(foldKey)
        && command.episodeOrdinal() != null
        && command.episodeOrdinal() == episode;
  }

  /** 필수 블록 회차별 남은 수 — 활성 사실 수와 그중 회차 사실 삭제·대상 전체 삭제가 걸린 수. 키는 {@code 회차:블록}이다. */
  private static Map<String, RequiredBlockCount> requiredBlockFacts(
      List<RequiredRow> rows, List<ParsedCommand> commands, Map<String, String> canonicalByKey) {
    Map<String, long[]> counts = new LinkedHashMap<>();
    for (RequiredRow row :
        rows.stream()
            .sorted(
                Comparator.comparingInt(RequiredRow::episodeOrdinal)
                    .thenComparing(RequiredRow::block, BlockTypeOrder.COMPARATOR))
            .toList()) {
      long[] count =
          counts.computeIfAbsent(row.episodeOrdinal() + ":" + row.block(), key -> new long[2]);
      count[0] += row.factCount();
      boolean removing =
          commands.stream()
              .map(ParsedCommand::scope)
              .filter(scope -> scope.action() == Action.REMOVE && scope.scope() != Scope.ITEM)
              .anyMatch(
                  scope ->
                      attaches(
                          scope,
                          row.block(),
                          row.foldKey(),
                          row.canonicalFoldKey(),
                          row.episodeOrdinal(),
                          canonicalByKey));
      if (removing) {
        count[1] += row.factCount();
      }
    }
    Map<String, RequiredBlockCount> result = new LinkedHashMap<>();
    counts.forEach((key, count) -> result.put(key, new RequiredBlockCount(count[0], count[1])));
    return result;
  }

  private List<ParsedCommand> parseCommands(List<CommandRow> rows) {
    List<ParsedCommand> commands = new ArrayList<>();
    for (CommandRow row : rows) {
      SourceFactScope.parse(
              objectMapper, ContractFunctionSql.DELTA_CORRECT, row.targetKey(), row.correction())
          .ifPresent(scope -> commands.add(new ParsedCommand(row, scope)));
    }
    return commands;
  }

  private PendingCommand toPendingCommand(ParsedCommand command) {
    CommandRow row = command.row();
    JsonNode correction = readJson(row.correction());
    JsonNode fields = correction == null ? null : correction.get("corrected_fields");
    return new PendingCommand(
        row.commandId(),
        command.scope().scope().wire(),
        command.scope().action().wire(),
        command.scope().factPath(),
        fields,
        row.actorName(),
        row.createdAt(),
        row.lastDigestFailure() == null
            ? null
            : new DigestFailure(row.lastDigestFailure(), row.lastDigestFailedAt()));
  }

  /**
   * 항목 경로 → 전체 지문 — 찾기 전용 자기 필드 지문은 싣지 않는다(쓰기가 보내는 지문은 원소 전체의 것이다).
   *
   * <p>목록이 내주는 지문과 쓰기가 대조하는 지문이 같은 읽기에서 나와야 해서 쓰기도 이것을 쓴다.
   */
  static Map<String, String> fullDigests(ObjectMapper objectMapper, String json) {
    Map<String, String> digests = new LinkedHashMap<>();
    JsonNode node = json == null ? null : objectMapper.readTree(json);
    if (node != null && node.isObject()) {
      for (Map.Entry<String, JsonNode> entry : node.properties()) {
        JsonNode full = entry.getValue().get("full");
        if (full != null && full.isString()) {
          digests.put(entry.getKey(), full.stringValue());
        }
      }
    }
    return digests;
  }

  /** 본문 안 엔티티 참조 값 — 이름표를 붙일 식별자다. */
  private static void collectEntityRefs(JsonNode node, Set<String> into) {
    if (node == null) {
      return;
    }
    if (node.isObject()) {
      for (Map.Entry<String, JsonNode> entry : node.properties()) {
        JsonNode value = entry.getValue();
        if (FactPolicy.ENTITY_REF_FIELDS.contains(entry.getKey()) && value.isString()) {
          into.add(value.stringValue());
        } else {
          collectEntityRefs(value, into);
        }
      }
    } else if (node.isArray()) {
      node.forEach(element -> collectEntityRefs(element, into));
    }
  }

  private JsonNode readJson(String json) {
    return json == null ? null : objectMapper.readTree(json);
  }

  private static String keyOf(String block, String foldKey) {
    return block + "\u0000" + foldKey;
  }

  /** 대상 식별 — 블록과 대표 키. */
  private record SubjectId(String block, String canonicalKey) {}

  /**
   * 쪽에 든 대상 하나 — 순서 재료와 저장 키.
   *
   * @param riskTier 위험 있으면 0, 없으면 1
   * @param label (회차, 저장 키, 순번) 첫 사실의 이름표
   * @param foldKeys 서로 다른 저장 키, 사전순
   */
  private record PageSubject(
      SubjectId id, int riskTier, int firstEpisode, String label, List<String> foldKeys) {

    FactSubjectOrder order() {
      return new FactSubjectOrder(riskTier, firstEpisode, id.block(), id.canonicalKey());
    }

    boolean hasRisk() {
      return riskTier == 0;
    }
  }

  /** 쪽 상세 한 줄 — 프록시 값을 한 번씩 꺼내 옮긴 것. 본문은 파싱해 둔다. */
  private record FactRow(
      int episodeOrdinal,
      String block,
      String lane,
      String fillerArcId,
      String foldKey,
      String canonicalFoldKey,
      int factOrdinal,
      int sameKeyCount,
      String kind,
      JsonNode payload,
      String itemDigests,
      String factOrigin,
      Integer originVersion,
      Instant extractedAt,
      String riskState,
      boolean forwardBleed,
      boolean hallucination,
      String hallucinationClaims) {

    static FactRow of(FactDetailRow row, JsonNode payload) {
      return new FactRow(
          row.getEpisodeOrdinal(),
          row.getBlock(),
          row.getLane(),
          row.getFillerArcId(),
          row.getFoldKey(),
          row.getCanonicalFoldKey(),
          row.getFactOrdinal(),
          row.getSameKeyCount(),
          row.getKind(),
          payload,
          row.getItemDigests(),
          row.getFactOrigin(),
          row.getOriginVersion(),
          row.getExtractedAt(),
          row.getRiskState(),
          row.getForwardBleed(),
          row.getHallucination(),
          row.getHallucinationClaims());
    }
  }

  /** 대기 명령 한 줄 — 프록시 값을 한 번씩 꺼내 옮긴 것. 대표 키는 그 키를 쓰는 활성 사실이 없으면 {@code null}이다. */
  private record CommandRow(
      UUID commandId,
      String actorName,
      Instant createdAt,
      String targetKey,
      String correction,
      String lastDigestFailure,
      Instant lastDigestFailedAt,
      String canonicalFoldKey) {

    static CommandRow of(ListedSourceFactCommandRow row) {
      return new CommandRow(
          row.getCommandId(),
          row.getActorName(),
          row.getCreatedAt(),
          row.getTargetKey(),
          row.getCorrection(),
          row.getLastDigestFailure(),
          row.getLastDigestFailedAt(),
          row.getCanonicalFoldKey());
    }
  }

  /** 필수 블록 사실 수 한 줄 — 프록시 값을 한 번씩 꺼내 옮긴 것. */
  private record RequiredRow(
      int episodeOrdinal, String block, String foldKey, String canonicalFoldKey, long factCount) {

    static RequiredRow of(RequiredBlockFactRow row) {
      return new RequiredRow(
          row.getEpisodeOrdinal(),
          row.getBlock(),
          row.getFoldKey(),
          row.getCanonicalFoldKey(),
          row.getFactCount());
    }
  }

  /** 대기 명령 한 줄과 그 범위. */
  private record ParsedCommand(CommandRow row, SourceFactScope scope) {}

  /** 쪽 재료 — 상세·사용처·이름·대기 명령·블록별 하한 규칙·필수 블록 수. */
  private record PageMaterial(
      List<FactRow> details,
      FactUsageIndex usage,
      List<EntityNameRow> names,
      List<CommandRow> commands,
      Map<String, List<FactItemBounds.Bound>> bounds,
      List<RequiredRow> required) {}
}
