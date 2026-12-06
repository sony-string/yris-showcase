package com.yris.admin.publish.service;

import com.yris.admin.publish.exception.PublishException;
import com.yris.admin.publish.service.PublishContractGateway.SeasonAxisRow;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.SequencedSet;
import java.util.TreeMap;

/**
 * 통산 회차를 <strong>시즌 좌표로 환산</strong>하고, 환산해도 되는 작품인지 먼저 판정한다(ARCH-FDH-146 §6 D-3).
 *
 * <p>계약이 회차별 시즌 좌표를 주지 않는다(뷰 25종·함수 16종 전수 확인). 주는 것은 시즌별 <strong>구간</strong>이라, 통산 {@code O}가 어느
 * 구간에 들면 그 시즌이고 시즌 내 번호는 {@code first_in_season_no + (O − first_ordinal)}이다.
 *
 * <p><strong>그 구간 표면의 등급이 「참고」다.</strong> 회차별 배정을 보장하지 않으므로 환산 결과를 그대로 믿을 수 없고, 대신 적재 전에 검사 5종을 돌려
 * 하나라도 걸리면 <strong>작품 통째로</strong> 거부한다. 절반만 넣으면 「1~700화만 들어간 작품」이 정상 상태로 존재하는데 화면엔 시각 하나뿐이라 «어디까지
 * 갔나»를 보여 줄 수단이 없다.
 *
 * <p><strong>검사 순서 자체가 계약이다.</strong> 첫 위반에서 멈추므로 순서가 곧 {@code detail}에 실리는 항목을 정한다 — 순서를 바꾸면 같은
 * 입력에 다른 {@code detail}이 나가고, 화면이 안내하는 다음 행동도 함께 바뀐다.
 *
 * <p>빈이 아니라 정적 유틸이다. 입력만으로 결과가 정해지는 순수 함수라 갈아 끼울 협력자가 없고, 그래서 부르는 쪽 단위 테스트에서 이것을 가짜로 세울 이유도 없다 —
 * 진짜를 그대로 쓰는 편이 «검사가 실제로 걸리는가»까지 함께 본다.
 */
public final class SeasonAxisResolver {

  private SeasonAxisResolver() {}

  /**
   * 검사 5종을 순서대로 돌리고 통과하면 환산기를 돌려준다.
   *
   * @param rows 계약이 준 시즌 구간 전량. <strong>시즌 미확보 묶음도 포함</strong>이며 그것이 검사 ①의 대상이다
   * @param ordinals 적재 대상 통산 회차 전량 — 오름차순. 검사 ⑤가 구간 합집합과 대조한다
   * @throws PublishException 검사가 걸리면 {@code season-axis-unresolved}. {@code detail}에 걸린 검사 번호와 그
   *     시즌을 싣는다
   */
  public static SeasonAxis resolve(List<SeasonAxisRow> rows, SequencedSet<Integer> ordinals) {
    checkSeasonAssigned(rows);
    checkNoFallback(rows);
    checkOrdinalSpanMatchesCount(rows);
    checkInSeasonSpanMatchesCount(rows);
    checkIntervalsCoverOrdinals(rows, ordinals);
    return new SeasonAxis(rows);
  }

  /** 검사 ① — 시즌 보간에 실패한 회차 묶음이 있으면 그 작품의 시즌 축을 신뢰할 수 없다. */
  private static void checkSeasonAssigned(List<SeasonAxisRow> rows) {
    for (SeasonAxisRow row : rows) {
      if (row.season() == null) {
        throw reject(
            1, null, "%d episode(s) have no season assigned".formatted(row.episodeCount()));
      }
    }
  }

  /** 검사 ② — 시즌 안에서 자리를 못 잡은 회차가 있으면 그 시즌 표기가 통산 구간으로만 성립한다. */
  private static void checkNoFallback(List<SeasonAxisRow> rows) {
    for (SeasonAxisRow row : rows) {
      if (row.seasonFallbackCount() > 0) {
        throw reject(
            2,
            row.season(),
            "%d episode(s) fell back to the ordinal axis".formatted(row.seasonFallbackCount()));
      }
    }
  }

  /** 검사 ③ — 통산 구간의 폭과 회차 수가 다르면 구간에 구멍이 있다. */
  private static void checkOrdinalSpanMatchesCount(List<SeasonAxisRow> rows) {
    for (SeasonAxisRow row : rows) {
      int span = row.lastOrdinal() - row.firstOrdinal() + 1;
      if (span != row.episodeCount()) {
        throw reject(
            3,
            row.season(),
            "ordinal span [%d, %d] holds %d slot(s) but %d episode(s) were collected"
                .formatted(row.firstOrdinal(), row.lastOrdinal(), span, row.episodeCount()));
      }
    }
  }

  /** 검사 ④ — 시즌 내 번호의 폭과 회차 수가 다르면 시즌 안에서 번호가 비거나 겹친다. */
  private static void checkInSeasonSpanMatchesCount(List<SeasonAxisRow> rows) {
    for (SeasonAxisRow row : rows) {
      int span = row.lastInSeasonNo() - row.firstInSeasonNo() + 1;
      if (span != row.episodeCount()) {
        throw reject(
            4,
            row.season(),
            "in-season span [%d, %d] holds %d slot(s) but %d episode(s) were collected"
                .formatted(row.firstInSeasonNo(), row.lastInSeasonNo(), span, row.episodeCount()));
      }
    }
  }

  /**
   * 검사 ⑤ — 구간끼리 겹치거나, 적재 대상 회차가 구간 합집합과 정확히 같지 않다.
   *
   * <p>두 갈래를 한 검사에 둔 것은 둘 다 «환산이 성립하지 않는다»는 같은 결론에 닿기 때문이다. 겹치면 한 통산 회차가 두 시즌에 속하고, 합집합과 다르면 어떤 회차는
   * 갈 곳이 없거나 아무도 안 쓰는 자리가 남는다.
   */
  private static void checkIntervalsCoverOrdinals(
      List<SeasonAxisRow> rows, SequencedSet<Integer> ordinals) {
    List<SeasonAxisRow> sorted = new ArrayList<>(rows);
    sorted.sort(Comparator.comparingInt(SeasonAxisRow::firstOrdinal));
    for (int index = 1; index < sorted.size(); index++) {
      SeasonAxisRow previous = sorted.get(index - 1);
      SeasonAxisRow current = sorted.get(index);
      if (current.firstOrdinal() <= previous.lastOrdinal()) {
        throw reject(
            5,
            current.season(),
            "ordinal span [%d, %d] overlaps season %d span [%d, %d]"
                .formatted(
                    current.firstOrdinal(),
                    current.lastOrdinal(),
                    previous.season(),
                    previous.firstOrdinal(),
                    previous.lastOrdinal()));
      }
    }
    for (Integer ordinal : ordinals) {
      if (seasonRowOf(sorted, ordinal) == null) {
        throw reject(
            5, null, "episode ordinal %d falls outside every season span".formatted(ordinal));
      }
    }
    long covered = sorted.stream().mapToLong(SeasonAxisRow::episodeCount).sum();
    if (covered != ordinals.size()) {
      throw reject(
          5,
          null,
          "season spans cover %d episode(s) but %d ordinal(s) are being loaded"
              .formatted(covered, ordinals.size()));
    }
  }

  private static SeasonAxisRow seasonRowOf(List<SeasonAxisRow> sorted, int ordinal) {
    for (SeasonAxisRow row : sorted) {
      if (row.firstOrdinal() <= ordinal && ordinal <= row.lastOrdinal()) {
        return row;
      }
    }
    return null;
  }

  private static PublishException reject(int check, Integer season, String detail) {
    return PublishException.seasonAxisUnresolved(
        "season axis check %d failed (season=%s): %s"
            .formatted(check, season == null ? "null" : season.toString(), detail));
  }

  /**
   * 검사를 통과한 시즌 구간 — 통산 회차를 좌표로 바꾼다.
   *
   * <p>검사를 통과한 뒤에만 만들어지므로 «구간에 없는 회차»는 여기 들어오지 않는다. 그럼에도 방어를 남기는 것은 이 객체가 검사와 다른 호출 경로에서 재사용될 수 있기
   * 때문이고, 그때 조용히 틀린 좌표를 내는 것보다 시끄럽게 터지는 쪽이 낫다.
   */
  public static final class SeasonAxis {

    private final TreeMap<Integer, SeasonAxisRow> byFirstOrdinal = new TreeMap<>();

    private SeasonAxis(List<SeasonAxisRow> rows) {
      for (SeasonAxisRow row : rows) {
        byFirstOrdinal.put(row.firstOrdinal(), row);
      }
    }

    /**
     * 통산 회차 하나의 시즌 좌표.
     *
     * <p><strong>비어 있을 수 있다.</strong> 적재 대상 회차는 검사 ⑤가 구간 합집합과 대조해 두었지만, <em>이미 저장된</em> 회차는 그 모수가
     * 아니다 — 수집분이 줄어 옛 회차가 구간 밖으로 밀려나는 상태가 실재한다. 그 경우를 예외가 아니라 «없음»으로 돌려주어야 부르는 쪽이 500이 아닌 통산 번호
     * 충돌(D-4)로 답할 수 있다.
     */
    public Optional<Coordinate> coordinateOf(int ordinal) {
      Map.Entry<Integer, SeasonAxisRow> entry = byFirstOrdinal.floorEntry(ordinal);
      if (entry == null || entry.getValue().lastOrdinal() < ordinal) {
        return Optional.empty();
      }
      SeasonAxisRow row = entry.getValue();
      return Optional.of(
          new Coordinate(row.season(), row.firstInSeasonNo() + (ordinal - row.firstOrdinal())));
    }
  }

  /**
   * 한 회차의 시즌 좌표.
   *
   * @param seasonNumber 시즌 번호 — 시즌을 나누지 않는 작품도 1을 받는다
   * @param episodeNumber 시즌 안에서 세는 회차 번호. 통산 번호가 아니다
   */
  public record Coordinate(int seasonNumber, int episodeNumber) {}
}
