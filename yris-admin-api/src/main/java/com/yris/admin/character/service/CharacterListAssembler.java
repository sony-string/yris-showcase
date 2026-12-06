package com.yris.admin.character.service;

import com.yris.admin.character.dto.interdomain.result.CharacterListResult;
import com.yris.admin.character.dto.interdomain.result.CharacterListResult.Cast;
import com.yris.admin.character.dto.interdomain.result.CharacterListResult.CastMatch;
import com.yris.admin.character.dto.interdomain.result.CharacterListResult.Member;
import com.yris.admin.character.dto.interdomain.result.CharacterListResult.Pending;
import com.yris.admin.character.dto.interdomain.result.CharacterListResult.Portrait;
import com.yris.admin.character.dto.interdomain.result.CharacterListResult.Row;
import com.yris.admin.character.dto.interdomain.result.CharacterListResult.Signals;
import com.yris.admin.character.dto.interdomain.result.CharacterListResult.Split;
import com.yris.admin.character.dto.interdomain.result.CharacterListResult.SplitSource;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.UnaryOperator;

/**
 * 세 표면의 행을 등장인물 탭 한 화면으로 조립한다 — 무리 묶기 · 정렬 · 반영 대기 붙이기 · 초상 주소. 순수 함수다.
 *
 * <p><strong>대표 행이 인물 행의 값을 낸다.</strong> 생성기가 짝·후보·신호·초상을 대표에만 기록하므로 구성원 행의 그 칸은 비어 있다. 무리를 합쳐 계산하는
 * 것은 사실 수 하나뿐이다.
 *
 * <p><strong>절대 실패하지 않는다.</strong> 대상이 목록에 없는 대기 결정은 붙일 자리가 없어 빠지고, 대표 행이 없는 무리는 엔티티 식별자가 가장 앞선
 * 구성원이 그 자리를 대신한다 — 한 건 때문에 목록 전체가 죽지 않는 것이 이 조회의 규율이다.
 */
final class CharacterListAssembler {

  /** 무리 사실 수 합 내림차순, 같으면 대표 엔티티 식별자 오름차순 — 사실이 많은 인물부터 검수한다. */
  private static final Comparator<Row> ROW_ORDER =
      Comparator.comparingInt(Row::factCount).reversed().thenComparing(Row::rootEntityId);

  private CharacterListAssembler() {}

  /**
   * 한 화면을 조립한다.
   *
   * @param portraitUrl 초상 저장 키를 절대 주소로 바꾼다. 키가 {@code null}이거나 주소를 만들 수 없으면 {@code null}을 돌려줘야 한다
   */
  static CharacterListResult assemble(Snapshot snapshot, UnaryOperator<String> portraitUrl) {
    Map<String, List<IdentityRow>> groups = groups(snapshot.identities());
    Map<String, IdentityRow> byId = new HashMap<>();
    snapshot.identities().forEach(row -> byId.put(row.member().entityId(), row));

    Map<String, List<Pending>> pendingByRoot = new HashMap<>();
    Map<String, List<Pending>> pendingByCast = new HashMap<>();
    for (Pending pending : snapshot.pending()) {
      if (pending.targetEntityId() != null) {
        IdentityRow target = byId.get(pending.targetEntityId());
        if (target != null) {
          append(pendingByRoot, target.rootEntityId(), pending);
        }
      } else if (pending.castId() != null) {
        append(pendingByCast, pending.castId(), pending);
        portraitRoots(pending.castId(), groups)
            .forEach(root -> append(pendingByRoot, root, pending));
      }
    }

    Map<String, CastRow> castById = new HashMap<>();
    snapshot.cast().forEach(row -> castById.putIfAbsent(row.castId(), row));

    List<Row> rows =
        groups.values().stream()
            .map(members -> row(members, byId, castById, portraitUrl, pendingByRoot))
            .sorted(ROW_ORDER)
            .toList();
    List<Cast> cast =
        snapshot.cast().stream().map(row -> cast(row, portraitUrl, pendingByCast)).toList();
    Instant observedAt =
        snapshot.identities().stream()
            .map(IdentityRow::observedAt)
            .filter(Objects::nonNull)
            .max(Comparator.naturalOrder())
            .orElse(null);
    return new CharacterListResult(!snapshot.cast().isEmpty(), observedAt, rows, cast);
  }

  /** 대표로 묶은 무리 — 무리마다 대표를 맨 앞에, 나머지는 엔티티 식별자 오름차순으로 세운다. */
  private static Map<String, List<IdentityRow>> groups(List<IdentityRow> identities) {
    Map<String, List<IdentityRow>> groups = new LinkedHashMap<>();
    identities.forEach(
        row -> groups.computeIfAbsent(row.rootEntityId(), root -> new ArrayList<>()).add(row));
    groups.replaceAll(
        (root, members) ->
            members.stream()
                .sorted(
                    Comparator.comparing(
                            (IdentityRow member) -> !member.member().entityId().equals(root))
                        .thenComparing(member -> member.member().entityId()))
                .toList());
    return groups;
  }

  /**
   * 초상 결정이 붙을 인물 행 — 그 번호의 초상이 붙은 대표, 없으면 그 번호와 짝지어졌거나 그 번호로 지정된 대표.
   *
   * <p>어느 쪽도 없으면 빈 목록이다(지정 해제 뒤 등). 그 결정은 출연 목록 행에만 붙는다.
   */
  private static List<String> portraitRoots(String castId, Map<String, List<IdentityRow>> groups) {
    List<IdentityRow> representatives = groups.values().stream().map(List::getFirst).toList();
    List<String> withPortrait =
        representatives.stream()
            .filter(row -> castId.equals(row.portraitCast()))
            .map(IdentityRow::rootEntityId)
            .toList();
    if (!withPortrait.isEmpty()) {
      return withPortrait;
    }
    return representatives.stream()
        .filter(
            row ->
                castId.equals(row.castDesignation())
                    || (row.castMatch() != null && castId.equals(row.castMatch().castId())))
        .map(IdentityRow::rootEntityId)
        .toList();
  }

  private static Row row(
      List<IdentityRow> members,
      Map<String, IdentityRow> byId,
      Map<String, CastRow> castById,
      UnaryOperator<String> portraitUrl,
      Map<String, List<Pending>> pendingByRoot) {
    IdentityRow representative = members.getFirst();
    String root = representative.rootEntityId();
    return new Row(
        root,
        representative.confident(),
        representative.nameClass(),
        representative.member().displayKo(),
        members.stream().mapToInt(member -> member.member().factCount()).sum(),
        members.stream().map(IdentityRow::member).toList(),
        representative.castDesignation(),
        representative.castMatch(),
        representative.castCandidates(),
        representative.signals(),
        portrait(representative, castById, portraitUrl),
        splitSource(members, byId),
        List.copyOf(pendingByRoot.getOrDefault(root, List.of())));
  }

  /**
   * 이 인물 행이 나누기로 생긴 새 인물인가 — 무리에서 대표부터 찾는다(새 인물이 다른 인물에 묶였어도 그 무리에 표시가 남는다).
   *
   * <p>기준 회차는 원래 엔티티 행의 규칙에서 읽는다. 뷰가 규칙 한 행을 양쪽 엔티티 행에 나눠 싣기 때문이다. 그 규칙을 못 찾으면 표시하지 않는다.
   */
  private static SplitSource splitSource(List<IdentityRow> members, Map<String, IdentityRow> byId) {
    return members.stream()
        .map(IdentityRow::splitSource)
        .filter(Objects::nonNull)
        .findFirst()
        .map(
            source -> {
              IdentityRow origin = byId.get(source);
              Split split = origin == null ? null : origin.member().split();
              return split == null ? null : new SplitSource(source, split.fromEpisode());
            })
        .orElse(null);
  }

  /**
   * 대표에 붙는 초상 — 공개 회차는 사람 값이 먼저다.
   *
   * <p>사람 값({@code revealFrom}·「안 보임」)은 출연 목록 행에 살고, 계산 값은 마지막 반영 실행이 대표 행에 남긴 것이다. 사람 값이 있으면 그것이
   * 답이고, 「안 보임」은 어느 회차에도 붙지 않으므로 회차가 없다.
   */
  private static Portrait portrait(
      IdentityRow representative,
      Map<String, CastRow> castById,
      UnaryOperator<String> portraitUrl) {
    String castId = representative.portraitCast();
    if (castId == null) {
      return null;
    }
    CastRow cast = castById.get(castId);
    if (cast == null) {
      return new Portrait(castId, null, representative.portraitReveal(), false, false);
    }
    Integer revealEpisode =
        cast.hidden()
            ? null
            : cast.revealFrom() != null ? cast.revealFrom() : representative.portraitReveal();
    return new Portrait(
        castId,
        portraitUrl.apply(cast.portraitKey()),
        revealEpisode,
        cast.hidden() || cast.revealFrom() != null,
        cast.hidden());
  }

  private static Cast cast(
      CastRow row, UnaryOperator<String> portraitUrl, Map<String, List<Pending>> pendingByCast) {
    return new Cast(
        row.castId(),
        row.nameFull(),
        row.nameNative(),
        row.role(),
        row.altNames(),
        row.altSpoilerNames(),
        portraitUrl.apply(row.portraitKey()),
        row.portraitEnabled(),
        row.identitySuspect(),
        row.revealFrom(),
        row.hidden(),
        List.copyOf(pendingByCast.getOrDefault(row.castId(), List.of())));
  }

  private static void append(Map<String, List<Pending>> target, String key, Pending pending) {
    target.computeIfAbsent(key, ignored -> new ArrayList<>()).add(pending);
  }

  /**
   * 목록 한 번의 재료 — 세 표면을 <strong>같은 읽기 트랜잭션</strong>에서 읽은 것이다. 시점이 갈리면 «대기 결정은 있는데 붙을 행에는 없음»이 생긴다.
   *
   * @param pending 반영 대기 등장인물 결정 — 최근 적재순
   */
  record Snapshot(List<IdentityRow> identities, List<CastRow> cast, List<Pending> pending) {}

  /**
   * 인물 엔티티 한 줄 — 뷰 행에서 JSON 칸을 푼 것.
   *
   * <p>구성원 칸({@link #member})을 뺀 나머지는 이 행이 대표일 때만 뜻이 있다.
   *
   * @param castMatch 출연 짝. 없으면 {@code null}이다
   * @param portraitCast 이 인물에 붙는 초상의 AniList 캐릭터 번호. 없으면 {@code null}이다
   * @param portraitReveal 마지막 반영 실행이 계산한 초상 공개 회차
   * @param observedAt 신호를 기록한 반영 실행 시각
   * @param splitSource 이 엔티티가 나누기로 생긴 새 인물이면 그 원래 엔티티. 아니면 {@code null}이다
   */
  record IdentityRow(
      String rootEntityId,
      Member member,
      boolean confident,
      String nameClass,
      String castDesignation,
      CastMatch castMatch,
      List<String> castCandidates,
      Signals signals,
      String portraitCast,
      Integer portraitReveal,
      Instant observedAt,
      String splitSource) {}

  /**
   * 출연 목록 한 줄 — 초상은 주소가 아니라 저장 키로 든다. 주소를 만드는 것은 배포 설정을 아는 조립 단계다.
   *
   * @param portraitKey 초상 저장 키. 없으면 {@code null}이다
   */
  record CastRow(
      String castId,
      String nameFull,
      String nameNative,
      String role,
      List<String> altNames,
      List<String> altSpoilerNames,
      String portraitKey,
      boolean portraitEnabled,
      boolean identitySuspect,
      Integer revealFrom,
      boolean hidden) {}
}
