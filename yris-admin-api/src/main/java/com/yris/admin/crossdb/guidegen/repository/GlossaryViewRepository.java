package com.yris.admin.crossdb.guidegen.repository;

import com.yris.admin.crossdb.guidegen.entity.GlossaryView;
import java.util.List;
import org.springframework.data.repository.Repository;

/**
 * 표기 등재 뷰 조회. 배선은 {@code GuideGenJpaConfig}가 준다.
 *
 * <p>목록은 <strong>전량</strong>이다 — 쪽 나누기도 갈래 좁히기도 서버가 하지 않는다. 좁히기가 전부 이미 받은 배열 위의 계산이라 전량을 한 번 받으면 필터
 * 전환이 네트워크 없이 끝난다.
 *
 * <p>동률 규칙을 조회가 덧댄다. 뷰 정의의 정렬이 노출 빈도 한 축뿐이라 걸지 않으면 같은 빈도의 행들이 실행마다 다른 순서로 온다.
 *
 * <p>{@code JpaRepository}가 아니라 {@code Repository} 마커를 상속한다 — 근거는 {@link
 * RegisteredAnimeViewRepository} 참조.
 */
public interface GlossaryViewRepository extends Repository<GlossaryView, String> {

  /** 한 작품의 등재 행 전량 — 노출 빈도 내림차순, 동률은 엔티티 식별자 오름차순. */
  List<GlossaryView> findByAnimeIdOrderByExposureCountDescEntityIdAsc(long animeId);

  /**
   * 그 등재가 계약 표면에 있는가 — 교정·회수·철회의 부재 판정이다.
   *
   * <p>계약도 없는 등재를 거부하지만 그것은 호출 시점의 거절이라 화면에는 계약 거부로 온다. 부재는 요청이 가리키는 대상이 없다는 뜻이므로 부르기 전에 제 사유로 갈라
   * 낸다.
   */
  boolean existsByAnimeIdAndEntityId(long animeId, String entityId);
}
