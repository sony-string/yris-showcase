package com.yris.admin.review.service;

import com.yris.admin.common.contract.ViewKey;
import com.yris.admin.crossdb.guidegen.repository.DeltaFactViewRepository;
import com.yris.admin.crossdb.guidegen.repository.DeltaFactViewRepository.UnknownUseViewRow;
import com.yris.admin.crossdb.guidegen.repository.DeltaFactViewRepository.UsageRow;
import com.yris.admin.review.dto.interdomain.query.FactUsageQuery;
import com.yris.admin.review.dto.interdomain.result.FactUsageResult;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 사실 하나의 사용처 전량 — 사실 목록에서 사용처를 펼칠 때 읽는다.
 *
 * <p>사용처는 회차·저장 키 단위다 — 같은 키의 사실(같은 회차에 둘 이상)은 같은 사용처를 나눠 갖는다. 사실이 없으면 출처 미기록 뷰까지 빈 목록이다(404가 아니다 —
 * 목록 조회라 «쓰인 곳이 없다»와 같은 답이다). 그래서 쓰인 곳이 하나도 없을 때만 사실이 있는지 한 번 더 본다.
 *
 * <p>정렬은 경계 오름차순, 같은 경계는 영어 먼저다 — 원어 뷰가 번역의 원천이라 먼저 읽힌다.
 */
@Service
@Transactional(transactionManager = "guideGenTransactionManager", readOnly = true)
public class FactUsageReader {

  private static final Comparator<String> LANG_ORDER =
      Comparator.comparing((String lang) -> !ApprovalPolicy.SOURCE_LANG.equals(lang))
          .thenComparing(Comparator.naturalOrder());

  private final DeltaFactViewRepository deltaFactViewRepository;

  public FactUsageReader(DeltaFactViewRepository deltaFactViewRepository) {
    this.deltaFactViewRepository = deltaFactViewRepository;
  }

  /** 사용처 전량. */
  public FactUsageResult usage(FactUsageQuery query) {
    long animeId = FactQueryParams.animeId(query.animeId());
    int episode = FactQueryParams.requiredPositive(query.episode(), "episode");
    String block = FactQueryParams.requiredText(query.block(), "block");
    String foldKey = FactQueryParams.requiredText(query.foldKey(), "foldKey");

    Map<String, ViewUse> views = new LinkedHashMap<>();
    for (UsageRow row : deltaFactViewRepository.findUsage(animeId, episode, block, foldKey)) {
      views
          .computeIfAbsent(
              new ViewKey(animeId, row.getBoundaryN(), row.getLang(), row.getViewBlockType())
                  .serialize(),
              key -> new ViewUse(key, row))
          .add(row);
    }
    List<FactUsageResult.Item> items =
        views.values().stream()
            .sorted(
                Comparator.comparingInt((ViewUse use) -> use.first().getBoundaryN())
                    .thenComparing(use -> use.first().getLang(), LANG_ORDER))
            .map(ViewUse::toItem)
            .toList();
    // 사용처가 0이면 사실이 없는 것일 수 있다 — 없는 사실에 출처 미기록 뷰를 실으면 화면이 «어딘가 쓰였을 수 있다»고 그린다.
    if (items.isEmpty()
        && deltaFactViewRepository.findFactTargets(animeId, episode, block, foldKey).isEmpty()) {
      return new FactUsageResult(List.of(), List.of());
    }

    List<FactUsageResult.UnknownView> unknown = new ArrayList<>();
    deltaFactViewRepository.findUnknownUseViews(animeId).stream()
        .filter(view -> block.equals(view.getViewBlockType()) && view.getBoundaryN() >= episode)
        .sorted(
            Comparator.comparingInt(UnknownUseViewRow::getBoundaryN)
                .thenComparing(UnknownUseViewRow::getLang, LANG_ORDER))
        .forEach(
            view ->
                unknown.add(
                    new FactUsageResult.UnknownView(
                        new ViewKey(animeId, view.getBoundaryN(), view.getLang(), block)
                            .serialize(),
                        view.getViewStatus())));
    return new FactUsageResult(items, unknown);
  }

  /** 뷰 하나에 모인 쓰임 — 쓰임 종류와 사실 경로를 겹치지 않게 모은다. */
  private static final class ViewUse {

    private final String viewKey;
    private final UsageRow first;
    private final Set<String> useKinds = new LinkedHashSet<>();
    private final Set<String> factPaths = new LinkedHashSet<>();

    ViewUse(String viewKey, UsageRow first) {
      this.viewKey = viewKey;
      this.first = first;
    }

    void add(UsageRow row) {
      useKinds.add(row.getUseKind());
      if (row.getFactPath() != null) {
        factPaths.add(row.getFactPath());
      }
    }

    UsageRow first() {
      return first;
    }

    FactUsageResult.Item toItem() {
      return new FactUsageResult.Item(
          viewKey,
          first.getBoundaryN(),
          first.getLang(),
          first.getViewBlockType(),
          first.getViewStatus(),
          first.getAdminEdited(),
          List.copyOf(useKinds),
          List.copyOf(factPaths));
    }
  }
}
