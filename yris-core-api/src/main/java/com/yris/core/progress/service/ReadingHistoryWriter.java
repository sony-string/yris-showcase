package com.yris.core.progress.service;

import com.yris.core.progress.ReadingHistoryAxis;
import com.yris.core.progress.SkipReason;
import com.yris.core.progress.dto.interdomain.command.DeclareProgressCommand;
import com.yris.core.progress.dto.interdomain.command.RecentViewRecordCommand;
import com.yris.core.progress.dto.interdomain.command.SyncReadingHistoryCommand;
import com.yris.core.progress.dto.interdomain.command.SyncReadingHistoryCommand.AxisEntry;
import com.yris.core.progress.dto.interdomain.result.ReadingHistorySyncResult;
import com.yris.core.progress.dto.interdomain.result.ReadingHistorySyncResult.SkippedEntry;
import com.yris.core.progress.entity.GuideProgress;
import com.yris.core.progress.entity.GuideRecentView;
import com.yris.core.progress.exception.AnimeNotFoundException;
import com.yris.core.progress.exception.EpisodeNotFoundException;
import com.yris.core.progress.repository.AnimeCatalogRepository;
import com.yris.core.progress.repository.AnimeCatalogRepository.EpisodeKey;
import com.yris.core.progress.repository.GuideProgressRepository;
import com.yris.core.progress.repository.GuideRecentViewRepository;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * 두 축 쓰기의 트랜잭션 실행부 — 전부 <b>표준 INSERT</b>다(§6 D-9).
 *
 * <p><b>진입 서비스와 갈라 둔 이유</b>: 중복 이벤트 흡수({@link DuplicateEvents})와 훅의 best-effort 처리는 <b>트랜잭션 경계
 * 바깥</b>에 있어야 한다 — 제약 위반이 난 트랜잭션은 이미 실패고, 안에서 예외를 삼키면 rollback-only가 호출자 트랜잭션까지 오염시킨다. 자기 호출은 프록시를
 * 타지 않으므로 경계를 클래스로 가른다.
 *
 * <p>두 축이 한 클래스에 있는 것은 <b>병합</b> 때문이다 — 병합만이 두 축을 한 트랜잭션으로 묶는 연산이다(§6 D-4). 선언·훅 메서드는 각자 자기 축의
 * 리포지토리만 만진다(FR-8 · SC-3).
 */
@Service
@RequiredArgsConstructor
public class ReadingHistoryWriter {

  private final GuideProgressRepository guideProgressRepository;
  private final GuideRecentViewRepository guideRecentViewRepository;
  private final AnimeCatalogRepository animeCatalogRepository;
  private final Clock clock;

  /**
   * 진행도 선언 (FR-5 · FR-9).
   *
   * <p>해석·검증을 통과한 회차로 <b>이벤트 행을 추가</b>한다 — 현재 값보다 낮은 회차도 그대로 쌓이고 파생 현재 진행도가 된다(D-31). 이 메서드는 {@code
   * guide_recent_view}를 읽지도 쓰지도 않는다(축 독립 — 케이스 8).
   */
  @Transactional(transactionManager = "transactionManager")
  public void declareProgress(DeclareProgressCommand command) {
    if (!animeCatalogRepository.existsAnime(command.animeId())) {
      throw new AnimeNotFoundException("작품 축에 없는 작품입니다: animeId=%d".formatted(command.animeId()));
    }
    long episodeId =
        animeCatalogRepository
            .findEpisodeId(command.animeId(), command.season(), command.episode())
            .orElseThrow(
                () ->
                    new EpisodeNotFoundException(
                        "그 작품에 없는 회차입니다: animeId=%d, season=%d, episode=%d"
                            .formatted(command.animeId(), command.season(), command.episode())));

    guideProgressRepository.save(
        GuideProgress.record(command.userId(), episodeId, clock.instant()));
  }

  /**
   * 최근 조회 기록 (FR-7 · §6 D-7).
   *
   * <p>{@code REQUIRES_NEW}인 이유: 호출자는 가이드 조회를 처리하던 트랜잭션 안에 있을 수 있는데, 여기서 실패해 그 트랜잭션이 rollback-only로
   * 표시되면 <b>기록 실패가 조회 응답을 실패시킨다</b> — best-effort 계약(ARCH §5)이 깨진다. 새 트랜잭션으로 떼어 두면 실패가 이 경계 안에서
   * 끝난다.
   *
   * <p>실존을 <b>재검증·재해석하지 않는다</b>(§6 D-7 — 2026-07-30 정렬): 호출자(guide)가 조회 과정에서 이미 해석한 {@code
   * episode_id}를 받는다 — 조회가 200으로 성립한 것 자체가 실존 증명이다. 무효 id가 오면 FK 위반이 이 트랜잭션 안에서 터지고, 호출자에게 가기 전에
   * {@code RecentViewService}가 삼킨다(케이스 13).
   */
  @Transactional(transactionManager = "transactionManager", propagation = Propagation.REQUIRES_NEW)
  public void recordRecentView(RecentViewRecordCommand command) {
    guideRecentViewRepository.save(
        GuideRecentView.record(command.userId(), command.episodeId(), clock.instant()));
  }

  /**
   * 동기화 병합 — 한 트랜잭션 (FR-11 · §6 D-4).
   *
   * <p>해석·저장·<b>응답 조립</b>까지 전부 이 트랜잭션 안이다. 조립을 커밋 뒤로 미루면 다른 탭의 쓰기가 병합 결과에 섞여 "전부-또는-전무"가 깨진다.
   *
   * <p>병합은 비교가 아니라 <b>이벤트 합집합</b>이다 — 로컬 항목을 전부 INSERT하되 이미 있는 이벤트는 넣지 않는다. 무효 항목은 그 항목만 건너뛰고
   * {@code skipped}에 싣는다(D-40) — 하나 때문에 전체를 실패시키면 작품 축 등록 지연 한 건이 로컬 이력을 통째로 날린다(ARCH §7).
   */
  @Transactional(transactionManager = "transactionManager")
  public ReadingHistorySyncResult merge(SyncReadingHistoryCommand command) {
    Instant now = clock.instant();

    Set<Long> requestedAnimeIds = new LinkedHashSet<>();
    command.progress().forEach(entry -> requestedAnimeIds.add(entry.animeId()));
    command.recentView().forEach(entry -> requestedAnimeIds.add(entry.animeId()));

    // 해석은 항목당이 아니라 배치 2회다 — 항목 수와 무관하게 IN 절 둘로 끝난다(SPEC §5).
    Set<Long> existingAnimeIds = animeCatalogRepository.findExistingAnimeIds(requestedAnimeIds);
    Map<EpisodeKey, Long> episodeIds = animeCatalogRepository.findEpisodeIds(existingAnimeIds);

    List<SkippedEntry> skipped = new ArrayList<>();
    List<Event> progressEvents =
        resolve(
            ReadingHistoryAxis.PROGRESS,
            command.progress(),
            existingAnimeIds,
            episodeIds,
            skipped,
            now);
    List<Event> recentViewEvents =
        resolve(
            ReadingHistoryAxis.RECENT_VIEW,
            command.recentView(),
            existingAnimeIds,
            episodeIds,
            skipped,
            now);

    appendProgress(command.userId(), progressEvents);
    appendRecentView(command.userId(), recentViewEvents);

    return new ReadingHistorySyncResult(
        ReadingHistoryAssembler.load(
            command.userId(),
            guideProgressRepository,
            guideRecentViewRepository,
            animeCatalogRepository),
        List.copyOf(skipped));
  }

  /**
   * 한 축의 로컬 항목을 저장할 이벤트로 바꾼다 — 해석 실패는 {@code skipped}로 빠진다.
   *
   * <p>축을 인자로 받아 같은 절차를 두 번 도는 것이 요점이다 — 축마다 다른 규칙을 두지 않는다(D-40).
   */
  private List<Event> resolve(
      ReadingHistoryAxis axis,
      List<AxisEntry> entries,
      Set<Long> existingAnimeIds,
      Map<EpisodeKey, Long> episodeIds,
      List<SkippedEntry> skipped,
      Instant now) {
    List<Event> events = new ArrayList<>();
    for (AxisEntry entry : entries) {
      if (!existingAnimeIds.contains(entry.animeId())) {
        skipped.add(skippedEntry(axis, entry, SkipReason.ANIME_NOT_FOUND));
        continue;
      }
      Long episodeId =
          episodeIds.get(new EpisodeKey(entry.animeId(), entry.season(), entry.episode()));
      if (episodeId == null) {
        skipped.add(skippedEntry(axis, entry, SkipReason.EPISODE_NOT_FOUND));
        continue;
      }
      events.add(new Event(episodeId, MergePolicy.cap(entry.updatedAt(), now)));
    }
    return events;
  }

  private void appendProgress(Long userId, List<Event> events) {
    if (events.isEmpty()) {
      return;
    }
    Set<Event> known =
        guideProgressRepository.findAllByUserIdAndEpisodeIdIn(userId, episodeIdsOf(events)).stream()
            .map(row -> new Event(row.getEpisodeId(), row.getCreatedAt()))
            .collect(Collectors.toCollection(HashSet::new));
    guideProgressRepository.saveAll(
        events.stream()
            .filter(known::add)
            .map(event -> GuideProgress.record(userId, event.episodeId(), event.createdAt()))
            .toList());
  }

  private void appendRecentView(Long userId, List<Event> events) {
    if (events.isEmpty()) {
      return;
    }
    Set<Event> known =
        guideRecentViewRepository
            .findAllByUserIdAndEpisodeIdIn(userId, episodeIdsOf(events))
            .stream()
            .map(row -> new Event(row.getEpisodeId(), row.getCreatedAt()))
            .collect(Collectors.toCollection(HashSet::new));
    guideRecentViewRepository.saveAll(
        events.stream()
            .filter(known::add)
            .map(event -> GuideRecentView.record(userId, event.episodeId(), event.createdAt()))
            .toList());
  }

  private Set<Long> episodeIdsOf(List<Event> events) {
    return events.stream().map(Event::episodeId).collect(Collectors.toSet());
  }

  private SkippedEntry skippedEntry(ReadingHistoryAxis axis, AxisEntry entry, SkipReason reason) {
    return new SkippedEntry(axis, entry.animeId(), entry.season(), entry.episode(), reason);
  }

  /**
   * 저장할 이벤트 하나 — 유니크 키 {@code (user_id, episode_id, created_at)}에서 사용자를 뺀 나머지다.
   *
   * <p>이 record가 중복 판정의 키를 겸한다: 이미 저장된 이벤트를 같은 모양으로 읽어 {@code Set}에 담아 두고, {@code Set.add}가 false를
   * 돌려주는 항목을 거른다 — 서버에 이미 있는 것과 요청 안에서 겹치는 것을 한 번에 흡수한다(케이스 19·20).
   */
  private record Event(long episodeId, Instant createdAt) {}
}
