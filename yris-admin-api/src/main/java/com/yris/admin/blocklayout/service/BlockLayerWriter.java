package com.yris.admin.blocklayout.service;

import com.yris.admin.crossdb.core.entity.AnimeBlockLayout;
import com.yris.admin.crossdb.core.entity.AnimeBlockLayoutItem;
import com.yris.admin.crossdb.core.entity.EpisodeBlockOverride;
import com.yris.admin.crossdb.core.entity.EpisodeBlockOverrideItem;
import com.yris.admin.crossdb.core.repository.AnimeBlockLayoutItemRepository;
import com.yris.admin.crossdb.core.repository.AnimeBlockLayoutRepository;
import com.yris.admin.crossdb.core.repository.EpisodeBlockOverrideItemRepository;
import com.yris.admin.crossdb.core.repository.EpisodeBlockOverrideRepository;
import java.time.Clock;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * {@code yris_core}에 쓰는 것 전부 — 반영과 상속 복귀.
 *
 * <p>이 슬라이스의 <strong>유일한 쓰기 경로</strong>다. 편집본을 서버에 두지 않으므로 반영 말고 이 표를 바꾸는 길이 없고, 반영은 그 층을 요청 본문과 같게
 * 만드는 조작이다 — 같은 본문으로 몇 번을 눌러도 결과가 같다.
 *
 * <p>쓰기 트랜잭션은 {@code yris_core} 하나로 닫힌다. 계약 뷰는 이 경계 밖에서 미리 읽고 들어온다({@link GeneratedBlockReader}).
 *
 * <p>트랜잭션 매니저 이름을 명시한다 — 생략하면 primary({@code yris_admin})에 붙어 크로스 DB 쓰기가 <strong>예외 없이</strong> 엉뚱한
 * 트랜잭션에 묶인다.
 */
@Service
@Transactional("coreTransactionManager")
public class BlockLayerWriter {

  private final AnimeBlockLayoutRepository animeBlockLayoutRepository;
  private final AnimeBlockLayoutItemRepository animeBlockLayoutItemRepository;
  private final EpisodeBlockOverrideRepository episodeBlockOverrideRepository;
  private final EpisodeBlockOverrideItemRepository episodeBlockOverrideItemRepository;
  private final Clock clock;

  public BlockLayerWriter(
      AnimeBlockLayoutRepository animeBlockLayoutRepository,
      AnimeBlockLayoutItemRepository animeBlockLayoutItemRepository,
      EpisodeBlockOverrideRepository episodeBlockOverrideRepository,
      EpisodeBlockOverrideItemRepository episodeBlockOverrideItemRepository,
      Clock clock) {
    this.animeBlockLayoutRepository = animeBlockLayoutRepository;
    this.animeBlockLayoutItemRepository = animeBlockLayoutItemRepository;
    this.episodeBlockOverrideRepository = episodeBlockOverrideRepository;
    this.episodeBlockOverrideItemRepository = episodeBlockOverrideItemRepository;
    this.clock = clock;
  }

  /**
   * 작품 기본 구성을 요청 본문으로 <strong>전량 교체</strong>한다.
   *
   * <p>순서가 규율이다: 구성 행을 확보하고 → 항목을 <strong>일괄 질의로</strong> 전부 지우고 → 요청 항목을 넣는다. 삭제가 파생 삭제(영속성 컨텍스트에
   * 쌓였다가 flush에 나가는 삭제)이면 Hibernate가 한 flush 안에서 <strong>삽입을 삭제보다 먼저</strong> 내보내, 순서를 뒤집는 반영이 옛
   * 항목과 새 항목을 같은 문장에서 만나 유일 제약에 걸린다. 일괄 삭제 질의는 호출 즉시 실행돼 그 순서를 코드가 쥔다.
   *
   * @param items 검증을 통과한 항목 전량. 어휘 밖 값이 있을 수 없다는 것을 타입이 이미 진다
   * @return 그 층에 실제로 들어간 블록 수
   */
  public int replaceAnimeLayer(long animeId, List<PlacedBlock> items) {
    AnimeBlockLayout layout =
        animeBlockLayoutRepository
            .findByAnimeId(animeId)
            .orElseGet(() -> animeBlockLayoutRepository.save(AnimeBlockLayout.of(animeId)));

    animeBlockLayoutItemRepository.deleteAllByLayoutId(layout.getId());
    animeBlockLayoutItemRepository.saveAll(
        items.stream()
            .map(
                item ->
                    AnimeBlockLayoutItem.of(layout.getId(), item.blockType(), item.displayOrder()))
            .toList());
    layout.markPublished(clock.instant());
    return items.size();
  }

  /**
   * 회차 예외 구성을 요청 본문으로 전량 교체한다 — <strong>상속에서 직접 설정으로의 전환을 겸한다</strong>.
   *
   * <p>상속 중이던 회차에 반영하면 구성 행이 생기고, 그 순간부터 그 회차는 작품 기본을 따르지 않는다. 요청 항목이 비어 있어도 마찬가지다 — 그것은 「작품 기본을
   * 따른다」가 아니라 「이 회차에는 아무 블록도 세우지 않는다」다.
   *
   * <p>삭제·삽입 순서를 코드가 쥐는 이유는 {@link #replaceAnimeLayer}와 같다.
   *
   * @return 그 층에 실제로 들어간 블록 수
   */
  public int replaceEpisodeLayer(long episodeId, List<PlacedBlock> items) {
    EpisodeBlockOverride override =
        episodeBlockOverrideRepository
            .findByEpisodeId(episodeId)
            .orElseGet(
                () -> episodeBlockOverrideRepository.save(EpisodeBlockOverride.of(episodeId)));

    episodeBlockOverrideItemRepository.deleteAllByOverrideId(override.getId());
    episodeBlockOverrideItemRepository.saveAll(
        items.stream()
            .map(
                item ->
                    EpisodeBlockOverrideItem.of(
                        override.getId(), item.blockType(), item.displayOrder()))
            .toList());
    override.markPublished(clock.instant());
    return items.size();
  }

  /**
   * 그 회차를 작품 기본으로 되돌린다 — 구성 행 삭제 하나다.
   *
   * <p>항목은 데이터베이스의 연쇄 삭제로 함께 사라진다. 애플리케이션이 지우지 않는다.
   *
   * <p>되돌릴 구성이 애초에 없어도 오류가 아니다. 이미 상속 중인 회차를 상속으로 되돌리는 것은 「아무것도 하지 않음」이지 실패가 아니다.
   */
  public void revertEpisodeToInheritance(long episodeId) {
    episodeBlockOverrideRepository.deleteByEpisodeId(episodeId);
  }
}
