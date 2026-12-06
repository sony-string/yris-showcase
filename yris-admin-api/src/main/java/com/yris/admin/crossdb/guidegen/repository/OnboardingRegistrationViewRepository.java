package com.yris.admin.crossdb.guidegen.repository;

import com.yris.admin.crossdb.guidegen.entity.OnboardingRegistrationView;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

/**
 * 등록 설정 뷰 조회. 배선은 {@code GuideGenJpaConfig}가 준다.
 *
 * <p>계약 표면 이름({@code v_onboarding_registration})은 엔티티의 {@code @Table}에만 있고 이 인터페이스에는 없다 — 표면 이름이
 * {@code crossdb/guidegen} 밖으로 나가지 않게 하는 봉쇄가 패키지 축·ArchUnit·DB GRANT 셋이다(ARCH §6 D-1).
 */
public interface OnboardingRegistrationViewRepository
    extends JpaRepository<OnboardingRegistrationView, Long> {

  /**
   * 중복 판정 모수 — 철회되지 않은 등록 설정 전량.
   *
   * <p>철회분을 빼는 이유는 오등록 회수 경로 때문이다. 지운 작품의 외부 식별자를 다시 쓰는 것이 이 스토리의 주 시나리오라(SPEC 케이스 14), 철회분까지 세면 그
   * 경로가 막힌다.
   */
  List<OnboardingRegistrationView> findByWithdrawnFalse();

  /**
   * 등록 설정 행이 실린 작품 식별자 전량(철회분 포함).
   *
   * <p>미완성 등록을 세는 조회가 이것과 core의 작품 목록을 맞춰 본다 — 철회분도 «설정이 실려 있는» 상태이므로 여기서는 거르지 않는다.
   */
  @Query("select v.animeId from OnboardingRegistrationView v")
  List<Long> findAllAnimeIds();
}
