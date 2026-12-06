package com.yris.admin.crossdb.guidegen.repository;

import com.yris.admin.crossdb.guidegen.entity.CharacterIdentityView;
import java.util.List;
import org.springframework.data.repository.Repository;

/**
 * 인물 엔티티 조회. 배선은 {@code GuideGenJpaConfig}가 준다.
 *
 * <p>작품 하나의 엔티티 <strong>전량</strong>을 한 번에 읽는다 — 대표로 묶는 일이 무리 전체를 봐야 끝나므로 쪽 나누기가 성립하지 않는다. 정렬은 응답을
 * 실행마다 같은 모양으로 만들기 위한 것이고, 인물 행의 순서는 묶은 뒤 서비스가 정한다.
 *
 * <p>{@code JpaRepository}가 아니라 {@code Repository} 마커를 상속한다 — 근거는 {@link
 * RegisteredAnimeViewRepository} 참조.
 */
public interface CharacterIdentityViewRepository extends Repository<CharacterIdentityView, String> {

  /** 한 작품의 인물 엔티티 전량 — 엔티티 식별자 오름차순. 엔티티가 없는 작품은 빈 목록이다. */
  List<CharacterIdentityView> findByAnimeIdOrderByEntityIdAsc(long animeId);
}
