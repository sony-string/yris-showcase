package com.yris.admin.review.service;

import java.util.Comparator;

/**
 * 사실 목록의 종전 서버 정렬 — SQL이 낸 순서를 견줄 기준이다.
 *
 * <p>대상 순서를 SQL로 옮기면서 자바 비교자({@link FactSubjectOrder#COMPARATOR})는 커서를 싸는 자리로만 남았다. 둘이 갈리면 배포 전에 받은
 * 커서가 다른 자리에서 이어지므로, 통합 테스트가 같은 고정물에 이 비교자를 적용한 순서와 쪽을 이어 받은 순서를 견준다. 비교자는 패키지 전용이라 같은 패키지 이름으로
 * 꺼낸다.
 */
public final class FactSubjectOrderOracle {

  /**
   * 대상 하나의 정렬 자리.
   *
   * @param riskTier 위험 있으면 0, 없으면 1
   */
  public record Position(int riskTier, int firstEpisode, String block, String subjectKey) {}

  /** 종전 비교자 그대로. */
  public static final Comparator<Position> COMPARATOR =
      Comparator.comparing(
          position ->
              new FactSubjectOrder(
                  position.riskTier(),
                  position.firstEpisode(),
                  position.block(),
                  position.subjectKey()),
          FactSubjectOrder.COMPARATOR);

  private FactSubjectOrderOracle() {}
}
