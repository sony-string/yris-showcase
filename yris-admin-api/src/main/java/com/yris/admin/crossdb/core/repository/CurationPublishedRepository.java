package com.yris.admin.crossdb.core.repository;

import com.yris.admin.crossdb.core.entity.CurationPublished;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

/**
 * {@code yris_core.curation_published} 접근.
 *
 * <p>반영은 전량 교체다 — 벌크 삭제가 호출 즉시 DB에 닿은 뒤 새 구성이 INSERT된다({@code ON CONFLICT} 불가 스키마의 의도된 사용법). 게시 여부
 * 단건 확인은 {@code existsById}로 충분하다(행 존재 = 게시).
 */
public interface CurationPublishedRepository extends JpaRepository<CurationPublished, Long> {

  /**
   * 반영 트랜잭션의 머리에서 이 표를 배타 잠금한다.
   *
   * <p>잠금이 없으면 동시 반영 둘이 서로의 미커밋 행을 못 본 채 지우고 넣어, 순서 유니크 충돌(500)이나 «뒤 반영이 조용히 안 먹힘»이 생긴다 — 잠금이 두 반영을
   * 직렬화해야 «뒤 커밋이 전량 교체로 승리»가 실제로 성립한다. EXCLUSIVE 모드는 읽기(페이지 모수 조회)를 막지 않는다.
   */
  @Modifying
  @Query(value = "LOCK TABLE curation_published IN EXCLUSIVE MODE", nativeQuery = true)
  void lockForReplace();

  @Modifying
  @Query("delete from CurationPublished p")
  void deleteAllRows();
}
