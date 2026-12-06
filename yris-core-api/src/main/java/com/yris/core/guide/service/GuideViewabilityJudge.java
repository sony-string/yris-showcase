package com.yris.core.guide.service;

import com.yris.core.guide.repository.GuideCatalogRepository;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.stereotype.Component;

/**
 * 가이드 열람 가능 여부의 판정 규칙 — 요청마다 판정하는 길과 서버 메모리 사본이 같은 규칙을 쓰도록 한 곳에 둔다.
 *
 * <p>판정은 «게시 상한 회차 이내에 공개된 회차가 하나라도 있는가»다. 게시 축(DynamoDB)이 답한 상한을 받아 공개 축(PG)의 가장 앞 공개 회차와 견준다.
 */
@Component
class GuideViewabilityJudge {

  private final GuideCatalogRepository catalogRepository;

  GuideViewabilityJudge(GuideCatalogRepository catalogRepository) {
    this.catalogRepository = catalogRepository;
  }

  /**
   * 저장소가 답한 작품만 판정한다 — 답하지 못한 작품은 결과에 없고, 호출부가 «모름»으로 다룬다.
   *
   * @param ceilings 작품별 게시 상한. 게시 이력이 없는 작품은 빈 값이다.
   */
  Map<Long, Boolean> judge(Map<Long, Optional<Integer>> ceilings) {
    // 게시 이력이 없는 작품은 회차 축을 볼 것도 없이 「없음」이다 — 전부 그렇다면 조회 자체를 건너뛴다.
    List<Long> published =
        ceilings.entrySet().stream()
            .filter(entry -> entry.getValue().isPresent())
            .map(Map.Entry::getKey)
            .sorted()
            .toList();
    Map<Long, Integer> firstOpened =
        published.isEmpty()
            ? Map.of()
            : catalogRepository.findFirstOpenedAbsoluteNumbers(published);

    Map<Long, Boolean> viewable = new HashMap<>();
    ceilings.forEach(
        (animeId, ceiling) -> {
          Integer first = firstOpened.get(animeId);
          viewable.put(animeId, ceiling.isPresent() && first != null && first <= ceiling.get());
        });
    return viewable;
  }
}
