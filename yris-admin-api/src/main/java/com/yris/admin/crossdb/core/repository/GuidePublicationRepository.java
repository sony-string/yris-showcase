package com.yris.admin.crossdb.core.repository;

import com.yris.admin.crossdb.core.entity.GuidePublication;
import com.yris.admin.crossdb.core.entity.GuidePublicationId;
import java.time.Instant;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** {@code yris_core.guide_publication} 접근 — 게시 시각 덮어쓰기. */
public interface GuidePublicationRepository
    extends JpaRepository<GuidePublication, GuidePublicationId> {

  /**
   * 그 (작품, 통산 회차, 언어)의 게시 시각을 넣거나 덮어쓴다.
   *
   * <p>«있나 보고 없으면 INSERT»로 쓰면 같은 경계를 겹쳐 게시할 때 뒤쪽이 기본 키 충돌 500이 된다. 충돌 시 갱신 한 문장이면 뒤쪽은 앞쪽 커밋을 기다렸다가
   * 시각만 바꾼다.
   */
  @Modifying
  @Query(
      value =
          "INSERT INTO guide_publication (anime_id, boundary_n, lang, published_at)"
              + " VALUES (:animeId, :boundaryN, :lang, :publishedAt)"
              + " ON CONFLICT (anime_id, boundary_n, lang)"
              + " DO UPDATE SET published_at = EXCLUDED.published_at",
      nativeQuery = true)
  int upsert(
      @Param("animeId") long animeId,
      @Param("boundaryN") int boundaryN,
      @Param("lang") String lang,
      @Param("publishedAt") Instant publishedAt);
}
