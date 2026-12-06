package com.yris.admin.crossdb.core.repository;

import com.yris.admin.crossdb.core.entity.EpisodeBlockOverride;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

/** 회차 예외 노출 구성 행 접근. */
public interface EpisodeBlockOverrideRepository extends JpaRepository<EpisodeBlockOverride, Long> {

  /** 그 회차의 구성 행 — 비어 있으면 그 회차는 작품 기본을 따르는 중이다. */
  Optional<EpisodeBlockOverride> findByEpisodeId(long episodeId);

  /**
   * 상속 복귀 — 그 회차의 구성 행을 지운다. 항목은 데이터베이스의 연쇄 삭제로 함께 사라진다.
   *
   * <p>지울 행이 없어도 오류가 아니다. 이미 상속 중인 회차를 상속으로 되돌리는 것은 「아무것도 하지 않음」이지 실패가 아니기 때문이다.
   */
  void deleteByEpisodeId(long episodeId);
}
