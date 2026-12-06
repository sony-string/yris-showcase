package com.yris.core.policy.repository;

import com.yris.core.policy.entity.PolicyVersion;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface PolicyVersionRepository extends JpaRepository<PolicyVersion, Long> {

  /**
   * 정책별 최신 발행 버전 — 발행 예약분(미래 {@code publishedAt})은 제외한다(ARCH §4).
   *
   * <p>동의 버전 판정의 기준 집합이다. 아직 한 번도 발행되지 않은 정책은 결과에 없다 — 발행 전 정책에 동의를 요구할 수는 없다.
   */
  @Query(
      """
      select pv from PolicyVersion pv
        join fetch pv.policy
       where pv.publishedAt <= :now
         and pv.version = (select max(other.version) from PolicyVersion other
                            where other.policy = pv.policy and other.publishedAt <= :now)
      """)
  List<PolicyVersion> findLatestPublished(@Param("now") Instant now);

  @Query(
      """
      select pv from PolicyVersion pv
        join fetch pv.policy p
       where p.slug = :slug
         and pv.publishedAt <= :now
         and pv.version = (select max(other.version) from PolicyVersion other
                            where other.policy = pv.policy and other.publishedAt <= :now)
      """)
  Optional<PolicyVersion> findLatestPublishedBySlug(
      @Param("slug") String slug, @Param("now") Instant now);
}
