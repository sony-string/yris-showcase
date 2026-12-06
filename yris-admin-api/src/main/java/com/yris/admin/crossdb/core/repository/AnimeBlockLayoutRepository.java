package com.yris.admin.crossdb.core.repository;

import com.yris.admin.crossdb.core.entity.AnimeBlockLayout;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

/**
 * 작품 기본 노출 구성 행 접근. 배선은 {@code CoreJpaConfig}가 준다(EntityManagerFactory·트랜잭션 매니저 모두 core 것).
 *
 * <p>쓰기 메서드를 열어 두는 것은 <strong>어드민이 이 표의 쓰기 주체이기 때문</strong>이다. 같은 표를 읽기만 하는 사용자 서빙 쪽은 저장·삭제 메서드가 아예
 * 없는 좁은 리포지토리로 둔다.
 */
public interface AnimeBlockLayoutRepository extends JpaRepository<AnimeBlockLayout, Long> {

  /**
   * 그 작품의 구성 행 — 없으면 한 번도 반영된 적이 없다는 뜻이다.
   *
   * <p>작품당 최대 하나라는 것은 데이터베이스의 유일 제약이 지므로 여기서 여럿을 받을 일이 없다.
   */
  Optional<AnimeBlockLayout> findByAnimeId(long animeId);
}
