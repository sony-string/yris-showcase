package com.yris.admin.cowatch.service;

import com.yris.admin.crossdb.cowatch.entity.CowatchEpisode;
import com.yris.admin.crossdb.cowatch.entity.CowatchEpisodeLink;
import com.yris.admin.crossdb.cowatch.entity.CowatchEpisodeLink.Media;
import com.yris.admin.crossdb.cowatch.entity.CowatchOttTitle;
import com.yris.admin.crossdb.cowatch.entity.LinkSource;
import com.yris.admin.crossdb.cowatch.entity.Provider;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * OTT 공용 병합 — 끼우기·다시 수집, 넷플릭스·TVING·쿠팡플레이 공용(SPEC-FDH-409-admin §5.2, LD-13). 쿠팡플레이는 TVING과 같은
 * 규칙이다(직접 링크 답 없음·목록 길이로 덮기·시작 커서, cowatch-extension#66).
 *
 * <p>회차 한 칸은 {@link Slot}이다 — 통산 순 회차와 <strong>한 OTT</strong>의 링크 행(없으면 빈 칸). 세 단계로 나뉘고 호출부가 단계 사이에
 * flush한다 — OTT 안 유일 값({@code video_id})은 먼저 비워야 다른 행이 채울 수 있다.
 *
 * <ol>
 *   <li>{@link #markGone} 사라짐: 넷플릭스는 T 출처 자동 링크 중 이번 목록에 없는 것과 살아 있지 않은 직접 링크, TVING·쿠팡플레이는 목록에 없는
 *       링크 전부(자동·직접)
 *   <li>{@link #restore} 돌아옴: T 출처 사라진 행의 옛 코드가 다시 살아 있으면 그 코드·같은 종류로 되돌림
 *   <li>{@link #fill} 채우기: 목록을 차례로 보며 커서 뒤 첫 빈 칸에 자동 링크. 이 작품이 이미 쓰는 코드는 커서를 그 칸 다음으로 옮기는 닻이다
 * </ol>
 *
 * <p><strong>사라진 행은 빈 칸이 아니다.</strong> 사라짐 표시는 그 코드가 돌아올 자리를 붙들고 있다 — 어드민이 링크를 떼면 비로소 빈 칸이 된다.
 *
 * <p>커서 시작값은 인자다. 넷플릭스는 늘 통산 1(위치 0)이고, TVING·쿠팡플레이는 {@link StartCursor}로 정한다.
 */
final class OttMerge {

  /** 미리보기가 칸에 넣는 저장하지 않는 행의 출처 — 실제 OTT 작품 행 ID와 겹치지 않는다. */
  private static final long PREVIEW_REF = -1L;

  private OttMerge() {}

  /** 회차 한 칸 — 통산 순 회차와 그 OTT 링크 행. 행이 없으면 빈 칸이다. */
  static final class Slot {

    private final CowatchEpisode episode;
    private CowatchEpisodeLink link;

    Slot(CowatchEpisode episode, CowatchEpisodeLink link) {
      this.episode = episode;
      this.link = link;
    }

    CowatchEpisode episode() {
      return episode;
    }

    CowatchEpisodeLink link() {
      return link;
    }

    String videoId() {
      return link == null ? null : link.getVideoId();
    }

    boolean isGone() {
      return link != null && link.isGone();
    }

    /** 채울 수 있는 빈 칸 — 그 OTT 링크 행이 없고 TMDB에서 빠지지 않은 회차. */
    boolean isFillable() {
      return link == null && !episode.isTmdbMissing();
    }

    /** 링크 행을 지운 뒤 — 빈 칸으로 만든다. 행 DELETE는 호출부가 한다. */
    void clear() {
      this.link = null;
    }

    /** 빈 칸에 새로 만든 행을 넣는다. */
    void replace(CowatchEpisodeLink link) {
      this.link = link;
    }

    boolean isFrom(long ottTitleRef) {
      return link != null && link.getOttTitleRef() != null && link.getOttTitleRef() == ottTitleRef;
    }
  }

  /**
   * 칸 목록 — 통산 순 회차마다 그 OTT 링크 행을 짝짓는다.
   *
   * @param episodes 지우지 않은 회차, 통산 순
   * @param links 그 작품의 링크 행(두 OTT 섞여도 된다 — 그 OTT 것만 쓴다)
   */
  static List<Slot> slots(
      List<CowatchEpisode> episodes, Provider provider, Collection<CowatchEpisodeLink> links) {
    Map<Long, CowatchEpisodeLink> byEpisode = new HashMap<>();
    links.stream()
        .filter(link -> link.getProvider() == provider)
        .forEach(link -> byEpisode.put(link.getCowatchEpisodeId(), link));
    List<Slot> slots = new ArrayList<>(episodes.size());
    for (CowatchEpisode episode : episodes) {
      slots.add(new Slot(episode, byEpisode.get(episode.getId())));
    }
    return slots;
  }

  /**
   * 붙은 OTT 작품 T 하나에 올린 것.
   *
   * <p>넷플릭스 직접 링크 답은 확인 대상(T 출처 직접 링크 중 목록에 없는 것)의 것만 읽는다 — 답의 {@code parentShowId}가 T면 살아 있음,
   * null이거나 다른 작품이면 살아 있지 않음, 답이 없으면 그 행은 이번에 바꾸지 않는다(SD-12). TVING·쿠팡플레이는 답이 없다 — 목록에 없는 직접 링크는
   * 사라짐이다(§3.2).
   *
   * @param videoIds 목록 — 올린 순서 그대로
   * @param media 코드 → 길이·구간(TVING·쿠팡플레이, 넷플릭스는 빈 맵)
   * @param manualChecks 넷플릭스 직접 링크 답(코드 → 답), 붙은 작품 전부가 같은 것을 나눠 쓴다. TVING·쿠팡플레이는 빈 맵
   */
  record Collected(
      Provider provider,
      List<String> videoIds,
      Map<String, Media> media,
      Map<String, ManualCheck> manualChecks) {

    Collected {
      videoIds = List.copyOf(videoIds);
    }

    /** 넷플릭스 목록 — 길이·구간 없음. */
    static Collected netflix(List<Long> videoIds, Map<Long, ManualCheck> manualChecks) {
      Map<String, ManualCheck> checks = new LinkedHashMap<>();
      manualChecks.forEach((videoId, check) -> checks.put(Long.toString(videoId), check));
      return new Collected(
          Provider.NETFLIX, videoIds.stream().map(String::valueOf).toList(), Map.of(), checks);
    }

    /** TVING 목록 — 직접 링크 답 없음. */
    static Collected tving(List<String> videoIds, Map<String, Media> media) {
      return new Collected(Provider.TVING, videoIds, media, Map.of());
    }

    /** 쿠팡플레이 목록 — TVING처럼 직접 링크 답 없음, 길이만(구간 없음). */
    static Collected coupangPlay(List<String> videoIds, Map<String, Media> media) {
      return new Collected(Provider.COUPANG_PLAY, videoIds, media, Map.of());
    }

    /** 넷플릭스 밖 OTT(TVING·쿠팡플레이) — 직접 링크 답이 없고, 목록에 없는 직접 링크는 사라짐이다. */
    private boolean answersManualLinks() {
      return provider == Provider.NETFLIX;
    }

    /** 1단계 판정 — 링크를 그대로 둘까. */
    boolean keeps(String videoId, LinkSource linkSource, String externalTitleId) {
      if (videoIds.contains(videoId)) {
        return true;
      }
      if (!answersManualLinks() || linkSource != LinkSource.MANUAL) {
        return false;
      }
      ManualCheck check = manualChecks.get(videoId);
      return check == null || check.belongsTo(Long.parseLong(externalTitleId));
    }

    /** 2단계 판정 — 사라진 코드가 돌아왔나. */
    boolean alive(String videoId, LinkSource linkSource, String externalTitleId) {
      if (videoIds.contains(videoId)) {
        return true;
      }
      if (!answersManualLinks() || linkSource != LinkSource.MANUAL) {
        return false;
      }
      ManualCheck check = manualChecks.get(videoId);
      return check != null && check.belongsTo(Long.parseLong(externalTitleId));
    }

    Media mediaOf(String videoId) {
      return media.getOrDefault(videoId, Media.NONE);
    }
  }

  /**
   * 1단계. 모든 T를 먼저 처리한다.
   *
   * @param collectedByRef 붙은 OTT 작품 행 ID → 올린 것
   * @return 이번에 사라진 회차의 통산 번호, 오름차순
   */
  static List<Integer> markGone(
      List<Slot> slots, List<CowatchOttTitle> attached, Map<Long, Collected> collectedByRef) {
    List<Integer> gone = new ArrayList<>();
    for (CowatchOttTitle title : attached) {
      Collected collected = collectedByRef.get(title.getId());
      if (collected == null) {
        continue;
      }
      for (Slot slot : slots) {
        if (slot.videoId() == null || !slot.isFrom(title.getId())) {
          continue;
        }
        if (!collected.keeps(slot.videoId(), slot.link.getLinkSource(), title.getExternalId())) {
          slot.link.markGone();
          gone.add(slot.episode.getCumulativeNumber());
        }
      }
    }
    return gone.stream().sorted().toList();
  }

  /**
   * 돌아옴 결과.
   *
   * @param returned 돌아온 회차의 통산 번호, 오름차순
   * @param removed 그 코드를 이 작품의 다른 칸이 써서 사라짐 표시를 지운 행 — 호출부가 DELETE한다
   */
  record Restored(List<Integer> returned, List<CowatchEpisodeLink> removed) {}

  /**
   * 2단계. 다른 같이보기 작품이 그 코드를 쓰면 되돌리지 않는다. 이 작품의 다른 칸이 쓰면 옛 행을 빈 칸으로 만든다(행을 지운다).
   *
   * @param usedByOtherTitles 지우지 않은 다른 같이보기 작품이 쓰는 코드(잠근 뒤 읽은 것)
   */
  static Restored restore(
      List<Slot> slots,
      List<CowatchOttTitle> attached,
      Map<Long, Collected> collectedByRef,
      Set<String> usedByOtherTitles) {
    List<Integer> returned = new ArrayList<>();
    List<CowatchEpisodeLink> removed = new ArrayList<>();
    for (CowatchOttTitle title : attached) {
      Collected collected = collectedByRef.get(title.getId());
      if (collected == null) {
        continue;
      }
      for (Slot slot : slots) {
        if (!slot.isGone() || !slot.isFrom(title.getId())) {
          continue;
        }
        String goneId = slot.link.getGoneVideoId();
        if (!collected.alive(goneId, slot.link.getLinkSource(), title.getExternalId())
            || usedByOtherTitles.contains(goneId)) {
          continue;
        }
        boolean usedHere =
            slots.stream().anyMatch(other -> other != slot && goneId.equals(other.videoId()));
        if (usedHere) {
          removed.add(slot.link);
          slot.link = null;
          continue;
        }
        slot.link.link(goneId, title.getId(), slot.link.getLinkSource());
        returned.add(slot.episode.getCumulativeNumber());
      }
    }
    return new Restored(returned.stream().sorted().toList(), List.copyOf(removed));
  }

  /**
   * 목록에 있는 링크 행의 길이·구간을 목록 값으로 덮는다(TVING·쿠팡플레이, §5.2). 넷플릭스 목록은 길이가 없어 바꾸는 것이 없다.
   *
   * @return 값이 바뀐 행
   */
  static List<CowatchEpisodeLink> refreshMedia(
      List<Slot> slots, List<CowatchOttTitle> attached, Map<Long, Collected> collectedByRef) {
    List<CowatchEpisodeLink> changed = new ArrayList<>();
    for (CowatchOttTitle title : attached) {
      Collected collected = collectedByRef.get(title.getId());
      if (collected == null || collected.provider() == Provider.NETFLIX) {
        continue;
      }
      for (Slot slot : slots) {
        if (slot.videoId() == null || !slot.isFrom(title.getId())) {
          continue;
        }
        if (collected.videoIds().contains(slot.videoId())
            && slot.link.changeMedia(collected.mediaOf(slot.videoId()))) {
          changed.add(slot.link);
        }
      }
    }
    return changed;
  }

  /**
   * 채우기 결과(시뮬레이션).
   *
   * @param start 이번에 쓴 커서 시작 위치(0부터) — 칸 수 이상이면 끝을 넘은 것이다
   * @param assignments 칸 위치 → 새로 끼울 코드, 위치 순
   * @param leftovers 빈 칸이 없어 끼우지 못한 코드(남는 회차)
   * @param inUseSkipped 다른 같이보기 작품이 써서 건너뛴 수
   */
  record FillPlan(
      int start, Map<Integer, String> assignments, List<String> leftovers, int inUseSkipped) {

    /** 새로 끼운 칸 중 가장 뒤 위치, 없으면 -1. */
    int lastAssigned() {
      return assignments.keySet().stream().mapToInt(Integer::intValue).max().orElse(-1);
    }
  }

  /**
   * 3단계의 계산 — 커서 = {@code start}에서 목록을 차례로 본다. 엔티티를 바꾸지 않으므로 미리보기도 같은 계산을 쓴다.
   *
   * @param slots 통산 순
   * @param start 커서 시작 위치(0부터)
   */
  static FillPlan planFill(
      List<Slot> slots, List<String> videoIds, Set<String> usedByOtherTitles, int start) {
    String[] linked = new String[slots.size()];
    boolean[] fillable = new boolean[slots.size()];
    Map<String, Integer> indexById = new HashMap<>();
    for (int index = 0; index < slots.size(); index++) {
      Slot slot = slots.get(index);
      linked[index] = slot.videoId();
      fillable[index] = slot.isFillable();
      if (slot.videoId() != null) {
        indexById.put(slot.videoId(), index);
      }
    }
    Map<Integer, String> assignments = new LinkedHashMap<>();
    List<String> leftovers = new ArrayList<>();
    int inUseSkipped = 0;
    int cursor = start;
    for (String videoId : videoIds) {
      Integer anchor = indexById.get(videoId);
      if (anchor != null) {
        cursor = anchor + 1;
        continue;
      }
      if (usedByOtherTitles.contains(videoId)) {
        inUseSkipped++;
        continue;
      }
      int target = cursor;
      while (target < slots.size() && !(fillable[target] && linked[target] == null)) {
        target++;
      }
      if (target >= slots.size()) {
        leftovers.add(videoId);
        continue;
      }
      linked[target] = videoId;
      fillable[target] = false;
      indexById.put(videoId, target);
      assignments.put(target, videoId);
      cursor = target + 1;
    }
    return new FillPlan(start, assignments, List.copyOf(leftovers), inUseSkipped);
  }

  /**
   * 3·4단계 — 계산대로 자동 링크 행을 만들어 칸에 넣고 T의 남는 회차를 이번 값으로 바꾼다. 새 행은 호출부가 저장한다({@link #unsaved}).
   *
   * @param start 커서 시작 위치(0부터)
   */
  static FillPlan fill(
      List<Slot> slots,
      CowatchOttTitle title,
      Collected collected,
      Set<String> usedByOtherTitles,
      int start,
      Instant now) {
    FillPlan plan = planFill(slots, collected.videoIds(), usedByOtherTitles, start);
    plan.assignments()
        .forEach(
            (index, videoId) -> {
              Slot slot = slots.get(index);
              slot.link =
                  CowatchEpisodeLink.linked(
                      slot.episode.getId(),
                      title.getProvider(),
                      videoId,
                      title.getId(),
                      LinkSource.AUTO,
                      collected.mediaOf(videoId),
                      now);
            });
    title.replaceLeftovers(plan.leftovers());
    return plan;
  }

  /**
   * 미리보기의 반영 — 계산한 짝을 저장하지 않는 행으로 칸에 넣어 다음 작품의 계산이 앞 작품 결과를 보게 한다(§5.2). 엔티티는 저장하지 않는다.
   *
   * @param snapshot 분리된 스냅샷 칸이어야 한다 — 영속 컨텍스트의 행을 넣으면 저장될 수 있다
   */
  static void simulate(List<Slot> snapshot, Provider provider, FillPlan plan, Instant now) {
    plan.assignments()
        .forEach(
            (index, videoId) -> {
              Slot slot = snapshot.get(index);
              slot.link =
                  CowatchEpisodeLink.linked(
                      slot.episode.getId(),
                      provider,
                      videoId,
                      PREVIEW_REF,
                      LinkSource.AUTO,
                      Media.NONE,
                      now);
            });
  }

  /** 아직 저장하지 않은 링크 행 — 채우기가 만든 것. */
  static List<CowatchEpisodeLink> unsaved(List<Slot> slots) {
    return slots.stream()
        .map(Slot::link)
        .filter(link -> link != null && link.getId() == null)
        .toList();
  }

  /** 지금 끼울 수 있는 빈 칸 수 — 그 OTT 링크 행이 없고 TMDB에서 빠지지 않은 회차. */
  static int fillableCount(List<Slot> slots) {
    return (int) slots.stream().filter(Slot::isFillable).count();
  }

  /** 그 OTT 작품이 출처인 행(링크·사라짐) 중 가장 뒤 위치, 없으면 -1. */
  static int lastSourceIndex(List<Slot> slots, long ottTitleRef) {
    for (int index = slots.size() - 1; index >= 0; index--) {
      if (slots.get(index).isFrom(ottTitleRef)) {
        return index;
      }
    }
    return -1;
  }

  /** 회차 ID의 칸 위치 — 없거나 지운 회차면 null. */
  static Integer indexOf(List<Slot> slots, Long cowatchEpisodeId) {
    if (cowatchEpisodeId == null) {
      return null;
    }
    for (int index = 0; index < slots.size(); index++) {
      if (slots.get(index).episode.getId() == cowatchEpisodeId.longValue()) {
        return index;
      }
    }
    return null;
  }

  /**
   * TVING 시작 커서(§5.2 표) — 붙인 순 작품마다 {@link #startOf} → (채우기) → {@link #advance}를 차례로 부른다.
   *
   * <ul>
   *   <li>저장된 시작 회차가 지우지 않은 회차면 그 회차
   *   <li>비었거나 지운 회차이고 바로 앞 TVING 작품이 있으면 앞 작품이 출처인 행 중 가장 뒤 회차의 다음. 앞 작품 행이 없으면 앞 작품의 시작 위치
   *   <li>앞 작품이 없으면 통산 1(위치 0)
   * </ul>
   *
   * <p>한 요청의 여러 작품과 다시 수집은 같은 메모리 칸에 앞 작품 결과를 반영한 뒤 다음 작품을 계산한다. 계산값은 저장하지 않는다.
   */
  static final class StartCursor {

    private boolean hasPrevious;
    private int previousStart;
    private int previousLast = -1;

    /**
     * @param storedIndex 저장된(요청한) 시작 회차의 칸 위치 — 비었거나 지운 회차면 null
     */
    int startOf(Integer storedIndex) {
      if (storedIndex != null) {
        return storedIndex;
      }
      if (!hasPrevious) {
        return 0;
      }
      return previousLast >= 0 ? previousLast + 1 : previousStart;
    }

    /**
     * @param start 이 작품이 쓴 시작 위치
     * @param lastSourceIndex 이 작품이 출처인 행 중 가장 뒤 위치, 없으면 -1
     */
    void advance(int start, int lastSourceIndex) {
      hasPrevious = true;
      previousStart = start;
      previousLast = lastSourceIndex;
    }
  }
}
