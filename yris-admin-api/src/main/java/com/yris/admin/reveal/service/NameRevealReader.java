package com.yris.admin.reveal.service;

import com.yris.admin.crossdb.guidegen.repository.NameRevealViewRepository;
import com.yris.admin.crossdb.guidegen.repository.NameRevealViewRepository.GroupRow;
import com.yris.admin.crossdb.guidegen.repository.NameRevealViewRepository.KindCountRow;
import com.yris.admin.crossdb.guidegen.repository.NameRevealViewRepository.NameRow;
import com.yris.admin.crossdb.guidegen.repository.ViewVersionsViewRepository;
import com.yris.admin.reveal.dto.interdomain.query.NameRevealGroupQuery;
import com.yris.admin.reveal.dto.interdomain.query.NameRevealListQuery;
import com.yris.admin.reveal.dto.interdomain.result.NameRevealGroupResult;
import com.yris.admin.reveal.dto.interdomain.result.NameRevealPageResult;
import com.yris.admin.reveal.exception.NameRevealException;
import com.yris.admin.reveal.service.NameRevealQueryParams.Kind;
import java.util.ArrayList;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * 공개 회차 탭의 조회 — 목록 한 쪽(문장 둘)과 묶음 하나.
 *
 * <p>묶기·거르기·정렬·쪽 끊기는 SQL이 하고 서버는 그 쪽의 묶음만 받는다. 작품의 이름 줄은 천 줄에 이르고 줄마다 가린 곳 수를 계산하므로, 전량을 받아 서버에서
 * 묶으면 쪽마다 그 비용을 다시 낸다.
 *
 * <p>묶음 요약(이름·종류·첫 등장)은 목록과 상세가 같은 SQL 조각으로 낸다 — 같은 묶음이 목록과 상세에서 다른 이름으로 불리지 않는다.
 */
@Service
@Transactional(transactionManager = "guideGenTransactionManager", readOnly = true)
public class NameRevealReader {

  /** 회차 고르기 상한의 기준 언어 — 원어 뷰가 경계를 먼저 세운다. */
  private static final String SOURCE_LANG = "en";

  private final NameRevealViewRepository nameRevealViewRepository;
  private final ViewVersionsViewRepository viewVersionsViewRepository;
  private final ObjectMapper objectMapper;

  public NameRevealReader(
      NameRevealViewRepository nameRevealViewRepository,
      ViewVersionsViewRepository viewVersionsViewRepository,
      ObjectMapper objectMapper) {
    this.nameRevealViewRepository = nameRevealViewRepository;
    this.viewVersionsViewRepository = viewVersionsViewRepository;
    this.objectMapper = objectMapper;
  }

  /**
   * 목록 한 쪽과 종류 칸별 묶음 수. 없는 작품은 빈 쪽이다.
   *
   * @throws NameRevealException 파라미터 형식 위반이면 {@code invalid-query}
   */
  public NameRevealPageResult page(NameRevealListQuery query) {
    long animeId = NameRevealQueryParams.animeId(query.animeId());
    Kind kind = NameRevealQueryParams.kind(query.kind());
    String pattern = NameRevealQueryParams.pattern(query.q());
    int page = NameRevealQueryParams.page(query.page());

    List<GroupRow> groups =
        nameRevealViewRepository.findGroupPage(
            animeId,
            kind.rowKinds(),
            pattern,
            NameRevealQueryParams.PAGE_SIZE,
            (long) (page - 1) * NameRevealQueryParams.PAGE_SIZE);
    KindCountRow counts =
        nameRevealViewRepository.countGroupsByKind(
            animeId, Kind.PERSON.rowKinds(), Kind.ABILITY_BATTLE.rowKinds(), pattern);

    return new NameRevealPageResult(
        groups.stream().map(this::toGroup).toList(),
        page,
        NameRevealQueryParams.PAGE_SIZE,
        kind == Kind.PERSON ? counts.getPerson() : counts.getAbilityBattle(),
        counts.getPerson(),
        counts.getAbilityBattle());
  }

  /**
   * 묶음 하나 — 요약과 줄 전부, 회차 고르기 상한.
   *
   * @throws NameRevealException 참조를 풀 수 없으면 {@code invalid-query}, 줄이 없으면 {@code not-found}
   */
  public NameRevealGroupResult group(NameRevealGroupQuery query) {
    long animeId = NameRevealQueryParams.animeId(query.animeId());
    String groupKey = GroupRef.decode(query.groupRef());

    List<NameRevealGroupResult.Row> rows = readRows(animeId, groupKey);
    if (rows.isEmpty()) {
      throw groupMissing(animeId, groupKey);
    }
    GroupRow summary =
        nameRevealViewRepository
            .findGroup(animeId, groupKey)
            .orElseThrow(() -> groupMissing(animeId, groupKey));
    return new NameRevealGroupResult(
        GroupRef.encode(groupKey),
        groupKey,
        summary.getKind(),
        summary.getNameKo(),
        summary.getNameEn(),
        summary.getFirstAppearance(),
        viewVersionsViewRepository.findMaxActiveBoundary(animeId, SOURCE_LANG),
        rows);
  }

  /**
   * 묶음의 지금 줄 — 상세 순서. 충돌 응답이 실을 줄을 새 읽기 트랜잭션에서 다시 읽는 자리다.
   *
   * @return 줄이 없으면 빈 목록
   */
  public List<NameRevealGroupResult.Row> rows(long animeId, String groupKey) {
    return readRows(animeId, groupKey);
  }

  private List<NameRevealGroupResult.Row> readRows(long animeId, String groupKey) {
    return nameRevealViewRepository.findGroupRows(animeId, groupKey).stream()
        .map(this::toRow)
        .toList();
  }

  private NameRevealPageResult.Group toGroup(GroupRow row) {
    return new NameRevealPageResult.Group(
        GroupRef.encode(row.getGroupKey()),
        row.getGroupKey(),
        row.getKind(),
        row.getNameKo(),
        row.getNameEn(),
        row.getSurfaceCount(),
        row.getMaskedCount(),
        row.getFirstAppearance(),
        row.getRevealStart(),
        row.getRevealUniform(),
        row.getLaterThanFirst(),
        row.getPinned(),
        row.getLastHumanActor(),
        row.getLastHumanAt(),
        row.getRecheck(),
        row.getRecheck()
            ? new NameRevealPageResult.RecheckNote(
                strings(row.getRecheckSurfaces()), row.getRecheckReleasedRevealStart())
            : null,
        row.getMaskPending());
  }

  private NameRevealGroupResult.Row toRow(NameRow row) {
    return new NameRevealGroupResult.Row(
        row.getNameKey(),
        row.getKind(),
        row.getRole(),
        row.getSource(),
        strings(row.getSurfaces()),
        row.getDisplayKo(),
        row.getRevealStart(),
        row.getBasis(),
        row.getPinned(),
        row.getLastHumanActor(),
        row.getLastHumanAt(),
        row.getRecheck(),
        strings(row.getRecheckSurfaces()),
        row.getRecheckReleasedRevealStart(),
        row.getMaskedCount(),
        row.getMaskPending());
  }

  /** JSON 문자열 배열 원문 → 목록. 원문이 없으면 빈 목록이다. */
  private List<String> strings(String json) {
    if (json == null) {
      return List.of();
    }
    List<String> values = new ArrayList<>();
    for (JsonNode element : objectMapper.readTree(json)) {
      values.add(element.asString());
    }
    return values;
  }

  private static NameRevealException groupMissing(long animeId, String groupKey) {
    return NameRevealException.notFound(
        "name reveal group %s of anime %d has no rows".formatted(groupKey, animeId));
  }
}
