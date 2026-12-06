package com.yris.admin.crossdb.guidegen.repository;

import com.yris.admin.crossdb.guidegen.entity.AnimeJobProgressView;
import org.springframework.data.jpa.repository.JpaRepository;

/**
 * 잡 이력 뷰 조회.
 *
 * <p>이 스토리가 쓰는 것은 {@code existsById} 하나다 — 행의 존재가 곧 «잡 실행 이력 있음»이라 별도 술어가 필요 없다.
 */
public interface AnimeJobProgressViewRepository extends JpaRepository<AnimeJobProgressView, Long> {}
