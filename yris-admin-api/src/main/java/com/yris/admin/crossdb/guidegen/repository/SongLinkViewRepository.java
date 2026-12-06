package com.yris.admin.crossdb.guidegen.repository;

import com.yris.admin.crossdb.guidegen.entity.SongLinkView;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.repository.Repository;

/**
 * 곡 링크 조회. 배선은 {@code GuideGenJpaConfig}가 준다.
 *
 * <p>{@code JpaRepository}가 아니라 {@code Repository} 마커를 상속한다 — 근거는 {@link
 * RegisteredAnimeViewRepository} 참조.
 */
public interface SongLinkViewRepository extends Repository<SongLinkView, UUID> {

  /**
   * 링크 한 건 — 승인·반려·재확인의 부재 판정이자 자리 판별의 재료다.
   *
   * @return 행이 없으면 비어 있다. 그 «비어 있음»이 곧 부재 판정이다
   */
  Optional<SongLinkView> findById(UUID linkId);

  /**
   * 그 작품의 링크 전량 — 곡 목록 조립이 자리(곡×플랫폼)마다 나눠 싣는다.
   *
   * @return 순서는 계약이 정하지 않는다 — 점수 내림차순 정렬은 조립이 확정한다
   */
  List<SongLinkView> findByAnimeId(long animeId);
}
