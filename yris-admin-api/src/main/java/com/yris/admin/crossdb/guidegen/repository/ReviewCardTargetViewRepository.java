package com.yris.admin.crossdb.guidegen.repository;

import com.yris.admin.crossdb.guidegen.entity.ReviewCardTargetView;
import com.yris.admin.crossdb.guidegen.entity.ReviewCardTargetViewId;
import java.util.List;
import java.util.Optional;
import org.springframework.data.repository.Repository;

/**
 * 카드별 값 교정 지목 조회 — 검수 상세가 <strong>동봉</strong>하는 값이다. 배선은 {@code GuideGenJpaConfig}가 준다.
 *
 * <p>화면용으로 따로 묻는 조회를 두지 않는다. 판정 재료가 한 호출로 완결돼야 화면의 영역 격리가 단순하고, 카드 지목은 본문 상한에 견주면 작은 부분이라 상세에 얹어도
 * 무게가 문제되지 않는다. 카드 한 장 조회는 근원 교정 적재가 화면이 지목한 카드를 다시 읽는 서버 내부 용도다.
 *
 * <p>{@code JpaRepository}가 아니라 {@code Repository} 마커를 상속한다 — 물려받으면 읽기 전용 뷰에 {@code save}·{@code
 * delete}가 열린다.
 */
public interface ReviewCardTargetViewRepository
    extends Repository<ReviewCardTargetView, ReviewCardTargetViewId> {

  /**
   * 한 뷰의 카드 지목 전량 — 게시본 안 경로 순.
   *
   * <p>정렬은 응답을 실행마다 같은 모양으로 만들기 위한 것이지 화면의 요구가 아니다 — 화면은 경로로 짝지어 쓰므로 순서에 뜻을 두지 않는다.
   */
  List<ReviewCardTargetView> findByAnimeIdAndBoundaryNAndLangAndBlockTypeOrderByViewPathAsc(
      long animeId, int boundaryN, String lang, String blockType);

  /**
   * 카드 한 장 — 근원 교정 적재가 화면이 지목한 경로로 접기 키·사실 경로·회차를 다시 읽는다.
   *
   * @return 활성 판에 그 경로의 카드가 없으면 비어 있다
   */
  Optional<ReviewCardTargetView> findByAnimeIdAndBoundaryNAndLangAndBlockTypeAndViewPath(
      long animeId, int boundaryN, String lang, String blockType, String viewPath);
}
