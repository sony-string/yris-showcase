package com.yris.admin.crossdb.core.repository;

import com.yris.admin.crossdb.core.entity.CurationReleaseEvent;
import java.time.Instant;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

/** {@code yris_core.curation_release_event} 접근 — 쓰기는 엔티티(append-only), 읽기는 네이티브 프로젝션. */
public interface CurationReleaseEventRepository extends JpaRepository<CurationReleaseEvent, Long> {

  /** 이력 조회가 한 번에 내는 최대 건수(2b 확정 — 서버 상한). 더 오랜 열람 요구가 실증되면 페이징을 가산한다. */
  int HISTORY_LIMIT = 20;

  /**
   * 최근 반영 이력 — 시간 역순. 같은 순간이 겹치면 식별자 역순으로 눌러 순서를 결정적으로 만든다.
   *
   * <p>{@code composition}을 텍스트로 캐스트해 내린다 — 스냅샷 해석(원소 → 응답 행)은 서비스 몫이다. LIMIT은 {@link
   * #HISTORY_LIMIT} 상수를 문자열 연결로 받는다 — 상한 값의 원천이 두 자리로 갈리면 개정 때 한쪽만 고쳐진다.
   */
  @Query(
      value =
          """
          SELECT e.id AS event_id,
                 e.applied_at AS applied_at,
                 e.actor_name AS actor_name,
                 e.composition::text AS composition
            FROM curation_release_event e
           ORDER BY e.applied_at DESC, e.id DESC
           LIMIT"""
              // 텍스트 블록은 줄 끝 공백을 지운다 — 공백을 연결 쪽에 두지 않으면 SQL이 LIMIT20이 된다.
              + " "
              + HISTORY_LIMIT,
      nativeQuery = true)
  List<ReleaseEventRow> findRecentRows();

  /** 반영 이력 한 줄 — 구성은 JSON 문자열 그대로다. */
  interface ReleaseEventRow {
    long getEventId();

    Instant getAppliedAt();

    String getActorName();

    String getComposition();
  }
}
