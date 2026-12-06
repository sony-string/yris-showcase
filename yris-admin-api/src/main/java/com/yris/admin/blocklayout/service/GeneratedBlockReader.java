package com.yris.admin.blocklayout.service;

import com.yris.admin.crossdb.core.entity.BlockType;
import com.yris.admin.crossdb.guidegen.repository.ViewVersionsViewRepository;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 그 작품에 <strong>어떤 블록이 만들어져 있는가</strong> — 파이프라인 계약 뷰에서 읽는다.
 *
 * <p>이 판정만 다른 논리 DB에 산다. 그래서 트랜잭션 경계가 따로 열리고, 구성 조회 한 번이 {@code yris_core} 읽기와 {@code
 * yris_guide_gen} 읽기 <strong>두 트랜잭션을 차례로</strong> 연다 — 두 데이터베이스를 하나의 트랜잭션으로 묶지 않는다.
 *
 * <p>쓰기 경로에서도 이 조회는 <strong>쓰기 트랜잭션 밖</strong>이다. 반영은 {@code yris_core} 하나로 닫히고, 계약 뷰는 그 앞에서 미리 읽어
 * 둔 값으로만 판정에 쓰인다.
 *
 * <p>트랜잭션 매니저 이름을 명시한다 — 생략하면 어드민 자기 DB 경계에 붙어 조회가 엉뚱한 데이터베이스를 본다.
 */
@Service
@Transactional(transactionManager = "guideGenTransactionManager", readOnly = true)
public class GeneratedBlockReader {

  private final ViewVersionsViewRepository viewVersionsViewRepository;

  public GeneratedBlockReader(ViewVersionsViewRepository viewVersionsViewRepository) {
    this.viewVersionsViewRepository = viewVersionsViewRepository;
  }

  /**
   * 만들어진 블록 종류 전량 — 작품 하나당 질의 하나다.
   *
   * <p><strong>어휘 밖 값은 조용히 버린다.</strong> 이 어휘의 소유자는 파이프라인이라 값이 하나 늘어나는 것은 정상이고, 그때 어드민이 터지면 아직 화면에
   * 세울 수도 없는 블록 때문에 있는 기능이 멈춘다. 어드민이 고를 수 있는 것은 자기가 아는 10종뿐이므로 모르는 값은 판정에 쓰이지 않는다.
   *
   * <p>파이프라인이 아직 한 번도 돌지 않았으면 빈 집합이다 — 그때 조회는 10행 전부를 미생성으로 내리고 반영은 빈 배열만 받아들인다.
   *
   * @return 그 작품에 한 번이라도 만들어진 블록 종류. 경계 회차와 언어를 가리지 않는다
   */
  public Set<BlockType> generatedBlockTypes(long animeId) {
    return viewVersionsViewRepository.findDistinctActiveBlockTypes(animeId).stream()
        .map(BlockType::tryFrom)
        .flatMap(Optional::stream)
        .collect(Collectors.toUnmodifiableSet());
  }
}
