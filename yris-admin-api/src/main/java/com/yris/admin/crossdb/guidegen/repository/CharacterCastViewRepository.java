package com.yris.admin.crossdb.guidegen.repository;

import com.yris.admin.crossdb.guidegen.entity.CharacterCastView;
import com.yris.admin.crossdb.guidegen.entity.CharacterCastViewId;
import java.util.List;
import org.springframework.data.repository.Repository;

/**
 * 출연 목록 조회. 배선은 {@code GuideGenJpaConfig}가 준다.
 *
 * <p>전량이다 — 출연 지정 대화 상자가 후보 밖의 행까지 찾고, 인물 행의 후보 번호를 이름으로 푸는 것도 이 목록이다. {@code JpaRepository}가 아니라
 * {@code Repository} 마커를 상속하는 근거는 {@link RegisteredAnimeViewRepository} 참조.
 */
public interface CharacterCastViewRepository
    extends Repository<CharacterCastView, CharacterCastViewId> {

  /** 한 작품의 출연 목록 전량 — 행 키 오름차순. 출연 목록이 없는 작품은 빈 목록이다. */
  List<CharacterCastView> findByAnimeIdOrderByEntityRefAsc(long animeId);
}
