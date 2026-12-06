package com.yris.admin.common.contract;

import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * 원천 사실을 고치거나 지우는 값 교정 명령이 <strong>어디까지</strong> 닿는가 — 대상 전체·회차 사실·항목 셋 중 하나.
 *
 * <p>같은 판정을 세 자리가 쓴다: 사실 목록의 대기 표시(어느 사실에 붙는가), 사실 목록 쓰기의 교체(어느 대기 명령과 겹치는가), 대기 명령 표면의 이름표·사실 식별.
 * 판정이 두 벌이면 화면이 «겹친다»고 보여 준 명령을 서버가 교체하지 않거나 그 반대가 된다 — 그래서 파서를 공용 자리에 하나만 둔다.
 *
 * <p>범위는 교정값의 키 모양으로 정한다. 회차가 없는 삭제와 회차가 없는 옛 명령은 대상 전체, 회차가 있고 경로가 없는 삭제는 회차 사실, 회차가 있는 고치기와 경로가
 * 있는 삭제는 항목이다. 고치기의 경로가 비면 사실 최상위의 자기 필드(경로 {@code ""})를 가리키고, 지문이 없는 옛 명령도 경로로 항목을 가리킨다.
 *
 * <p><strong>읽지 못하면 비어 있다.</strong> 이 파서는 목록 조회·이름표 조립 경로에 있어 예외를 던지지 않는다 — 형태가 어긋난 명령 한 건 때문에 목록이
 * 통째로 죽지 않는다. 명령이 원천 사실 교정이 아니어도(유형이 다르거나 접기 키가 없으면) 비어 있다.
 *
 * @param blockType 대상 키의 블록 종류 — 사실의 블록과 같아야 그 사실에 붙는다. 대상 키에 없으면 {@code null}
 * @param foldKey 교정값의 접기 키(사실의 저장 키)
 * @param episodeOrdinal 교정값의 회차. 없거나 정수가 아니면 {@code null}
 * @param factPath 교정값의 사실 안 경로. 없으면 {@code null}, 빈 문자열이면 사실 최상위
 * @param itemDigest 교정값의 항목 지문. 없으면 {@code null}
 * @param targetBoundary 대상 키의 경계 회차 — 대상 전체 삭제가 닿는 회차 상한이다. 없으면 {@code null}
 * @param action 고치기인가 지우기인가
 * @param scope 닿는 범위
 */
public record SourceFactScope(
    String blockType,
    String foldKey,
    Integer episodeOrdinal,
    String factPath,
    String itemDigest,
    Integer targetBoundary,
    Action action,
    Scope scope) {

  /** 원천 사실 교정의 명령 유형. */
  private static final String DELTA_CORRECT = "delta_correct";

  /** 고치기·지우기 — 와이어 표기는 소문자 한 낱말이다. */
  public enum Action {
    CORRECT("correct"),
    REMOVE("remove");

    private final String wire;

    Action(String wire) {
      this.wire = wire;
    }

    /** 와이어 표기. */
    public String wire() {
      return wire;
    }
  }

  /** 닿는 범위 — 대상 전체 ⊃ 회차 사실 ⊃ 항목. */
  public enum Scope {
    SUBJECT("subject"),
    FACT("fact"),
    ITEM("item");

    private final String wire;

    Scope(String wire) {
      this.wire = wire;
    }

    /** 와이어 표기. */
    public String wire() {
      return wire;
    }
  }

  /**
   * 명령 한 건을 읽는다.
   *
   * @param objectMapper JSON 원문을 읽는 매퍼
   * @param commandType 명령 유형
   * @param targetKeyJson 대상 키 원문
   * @param correctionJson 교정값 원문
   * @return 원천 사실 교정이 아니거나 읽지 못하면 비어 있다
   */
  public static Optional<SourceFactScope> parse(
      ObjectMapper objectMapper, String commandType, String targetKeyJson, String correctionJson) {
    if (!DELTA_CORRECT.equals(commandType) || correctionJson == null) {
      return Optional.empty();
    }
    try {
      JsonNode correction = objectMapper.readTree(correctionJson);
      JsonNode targetKey = targetKeyJson == null ? null : objectMapper.readTree(targetKeyJson);
      return parse(targetKey, correction);
    } catch (JacksonException exception) {
      return Optional.empty();
    }
  }

  /**
   * 이미 읽은 대상 키·교정값에서.
   *
   * @return 교정값에 문자열 접기 키가 없으면 비어 있다
   */
  public static Optional<SourceFactScope> parse(JsonNode targetKey, JsonNode correction) {
    if (correction == null || !correction.isObject()) {
      return Optional.empty();
    }
    JsonNode foldKey = correction.get("fold_key");
    if (foldKey == null || !foldKey.isString() || foldKey.stringValue().isEmpty()) {
      return Optional.empty();
    }
    Integer episode = integer(correction.get("episode_ordinal"));
    String factPath = text(correction.get("fact_path"));
    JsonNode remove = correction.get("remove");
    Action action =
        remove != null && remove.isBoolean() && remove.booleanValue()
            ? Action.REMOVE
            : Action.CORRECT;
    Scope scope;
    if (episode == null) {
      scope = Scope.SUBJECT;
    } else if (action == Action.REMOVE && (factPath == null || factPath.isEmpty())) {
      scope = Scope.FACT;
    } else {
      scope = Scope.ITEM;
    }
    boolean objectKey = targetKey != null && targetKey.isObject();
    return Optional.of(
        new SourceFactScope(
            objectKey ? text(targetKey.get("block_type")) : null,
            foldKey.stringValue(),
            episode,
            factPath,
            text(correction.get("item_digest")),
            objectKey ? integer(targetKey.get("boundary_n")) : null,
            action,
            scope));
  }

  /** 사실 안 경로 — 없으면 사실 최상위({@code ""})다. */
  public String path() {
    return factPath == null ? "" : factPath;
  }

  /** 다른 명령과 같은 자리를 건드리는가 — 사실 안에 같은 지문의 원소가 둘 이상인 경우가 없을 때. */
  public boolean overlaps(SourceFactScope other, boolean sameSubjectGroup) {
    return overlaps(other, sameSubjectGroup, Set.of());
  }

  /**
   * 다른 명령과 같은 자리를 건드리는가.
   *
   * <p>어느 한쪽이 대상 전체면 저장 키가 같거나 같은 대표 묶음이면 겹친다(대상 전체 삭제는 대표 묶음의 키 전부에 닿는다). 그 밖에는 저장 키와 회차가 같아야 하고,
   * 한쪽이 회차 사실 삭제면 겹친다. 둘 다 항목이면 고치기끼리는 같은 원소일 때(둘 다 지문이 있고 그 지문이 사실 안에 하나뿐이면 지문으로, 아니면 경로로 — 최상위
   * {@code ""}끼리는 같다), 삭제가 끼면 같은 원소이거나 삭제 경로의 하위일 때 겹친다. 최상위 경로는 어떤 삭제 경로의 하위도 아니다.
   *
   * <p>같은 값의 원소가 한 배열에 둘이면(추출 중복) 지문도 같다. 그때 지문으로 견주면 한 사본의 삭제 대기가 다른 사본의 고치기에 «교체»로 취소되고 중복이 남는다 —
   * 그래서 사실 안에 여럿인 지문은 원소를 가르지 못하고 경로로 견준다.
   *
   * @param other 견줄 명령
   * @param sameSubjectGroup 두 저장 키가 같은 대표 묶음인가 — 대상 전체 판정에만 쓴다
   * @param ambiguousDigests 그 사실의 지금 항목 지문 중 둘 이상의 원소가 가진 지문
   */
  public boolean overlaps(
      SourceFactScope other, boolean sameSubjectGroup, Set<String> ambiguousDigests) {
    if (!Objects.equals(blockType, other.blockType)) {
      return false;
    }
    boolean sameKey = foldKey.equals(other.foldKey);
    if (scope == Scope.SUBJECT || other.scope == Scope.SUBJECT) {
      return sameKey || sameSubjectGroup;
    }
    if (!sameKey || !Objects.equals(episodeOrdinal, other.episodeOrdinal)) {
      return false;
    }
    if (scope == Scope.FACT || other.scope == Scope.FACT) {
      return true;
    }
    if (sameElement(other, ambiguousDigests)) {
      return true;
    }
    if (action == Action.REMOVE && under(other.path(), path())) {
      return true;
    }
    return other.action == Action.REMOVE && under(path(), other.path());
  }

  /** 같은 원소인가 — 둘 다 지문이 있고 그 지문이 사실 안에 하나뿐이면 지문으로, 아니면 경로로. */
  private boolean sameElement(SourceFactScope other, Set<String> ambiguousDigests) {
    if (itemDigest != null && other.itemDigest != null) {
      if (!itemDigest.equals(other.itemDigest)) {
        return false;
      }
      if (!ambiguousDigests.contains(itemDigest)) {
        return true;
      }
    }
    return path().equals(other.path());
  }

  /** {@code path}가 {@code removalPath}의 하위인가 — 최상위 경로는 어느 쪽에 와도 하위 관계가 아니다. */
  private static boolean under(String path, String removalPath) {
    return !path.isEmpty() && !removalPath.isEmpty() && path.startsWith(removalPath + ".");
  }

  private static String text(JsonNode node) {
    return node != null && node.isString() ? node.stringValue() : null;
  }

  private static Integer integer(JsonNode node) {
    return node != null && node.isIntegralNumber() && node.canConvertToInt()
        ? node.intValue()
        : null;
  }
}
