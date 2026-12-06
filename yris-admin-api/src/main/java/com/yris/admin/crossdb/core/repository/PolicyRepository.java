package com.yris.admin.crossdb.core.repository;

import com.yris.admin.crossdb.core.entity.Policy;
import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** {@code yris_core.policy} 접근 — 슬러그 조회, 시행 잠금, 없으면 만들기. */
public interface PolicyRepository extends JpaRepository<Policy, Long> {

  Optional<Policy> findBySlug(String slug);

  /**
   * 정책 행을 잠그고 읽는다 — «지금 시행»의 진입점(LD-2).
   *
   * <p>같은 정책의 두 시행이 겹치면 뒤 시행은 앞 시행의 core 커밋을 기다렸다가 그 번호를 보고 버전 만들기를 건너뛴다. 잠금이 없으면 둘 다 «번호 없음»을 보고
   * 같은 번호를 INSERT 해 유일 제약 500이 된다.
   */
  @Lock(LockModeType.PESSIMISTIC_WRITE)
  @Query("select p from Policy p where p.slug = :slug")
  Optional<Policy> findBySlugForUpdate(@Param("slug") String slug);

  /**
   * 정책 행이 없으면 만든다 — 이미 있으면 아무것도 하지 않는다.
   *
   * <p>«있나 보고 없으면 INSERT»로 쓰면 같은 슬러그의 동시 「새 버전」이 둘 다 «없음»을 보고 뒤쪽이 유일 제약({@code uk_policy_slug})
   * 500이 된다. 충돌 무시 한 문장이면 뒤쪽은 앞쪽 커밋을 기다렸다가 조용히 지나간다.
   *
   * @return 넣은 행 수 — 이미 있었으면 0
   */
  @Modifying
  @Query(
      value =
          "INSERT INTO policy (slug, created_at) VALUES (:slug, :createdAt)"
              + " ON CONFLICT (slug) DO NOTHING",
      nativeQuery = true)
  int insertIfAbsent(@Param("slug") String slug, @Param("createdAt") Instant createdAt);
}
