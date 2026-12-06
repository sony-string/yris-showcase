package com.yris.admin.blocklayout.service;

import com.yris.admin.blocklayout.dto.interdomain.command.PublishBlockLayoutCommand;
import com.yris.admin.blocklayout.dto.interdomain.result.PublishBlockLayoutResult;
import com.yris.admin.blocklayout.exception.BlockLayoutException;
import com.yris.admin.common.guidepage.GuidePageCache;
import com.yris.admin.crossdb.core.entity.BlockType;
import java.util.List;
import java.util.Set;
import org.springframework.stereotype.Service;

/**
 * 반영과 상속 복귀의 진입점 — 이 슬라이스의 <strong>유일한 쓰기 경로</strong>.
 *
 * <p>순서가 계약이다: <strong>검증 → 대상 실존 → 생성 여부 → 쓰기</strong>. 앞의 셋 중 하나라도 걸리면 아무것도 바뀌지 않는다. 반영이 층 단위 전량
 * 교체라 절반만 받아들이면 어드민이 보낸 적 없는 구성이 사용자에게 나가기 때문이다.
 *
 * <p>트랜잭션 경계를 직접 열지 않는다 — 쓰기 경계는 {@link BlockLayerWriter}가, 계약 뷰 조회 경계는 {@link
 * GeneratedBlockReader}가 각자 연다. 그래서 계약 뷰 읽기가 <strong>쓰기 트랜잭션 밖</strong>에 남고, 쓰기는 {@code yris_core}
 * 하나로 닫힌다.
 *
 * <p>쓰기가 끝나면 그 작품의 가이드 페이지 캐시를 지운다. 블록 구성이 가이드 페이지 첫 HTML의 본문을 정하므로, 내린 블록이 그 HTML에 한 시간 남지 않게 한다.
 * 검증에서 걸리면 아무것도 바뀌지 않았으므로 지우지 않는다.
 */
@Service
public class BlockLayoutService {

  private final BlockLayerReader layerReader;
  private final BlockLayerWriter layerWriter;
  private final GeneratedBlockReader generatedBlockReader;
  private final GuidePageCache guidePageCache;

  public BlockLayoutService(
      BlockLayerReader layerReader,
      BlockLayerWriter layerWriter,
      GeneratedBlockReader generatedBlockReader,
      GuidePageCache guidePageCache) {
    this.layerReader = layerReader;
    this.layerWriter = layerWriter;
    this.generatedBlockReader = generatedBlockReader;
    this.guidePageCache = guidePageCache;
  }

  /**
   * 작품 기본 구성 반영 — 그 작품의 회차 구성은 건드리지 않는다.
   *
   * <p>본문이 그 층의 <strong>최종</strong> 구성이다. 요청에 없는 블록은 「그대로 둔다」가 아니라 「내린다」이며, 같은 본문으로 몇 번을 눌러도 결과가
   * 같다.
   *
   * @param command 그 층에 세울 블록 전량. 빈 목록은 「아무 블록도 세우지 않는다」이고 오류가 아니다
   * @return 그 층에 실제로 들어간 블록 수 — 확인 모달이 이 수를 먼저 보여 준다
   * @throws BlockLayoutException 본문이 어휘·자리 번호 규칙을 어기거나({@code 400}), 작품이 없거나({@code 404}), 아직 만들어지지
   *     않은 블록이 섞여 있으면({@code 409})
   */
  public PublishBlockLayoutResult publishAnimeBlockLayout(
      long animeId, PublishBlockLayoutCommand command) {
    List<PlacedBlock> items = BlockLayoutRequestValidator.validate(command);
    requireAnime(animeId);
    requireGenerated(animeId, items);
    int placed = layerWriter.replaceAnimeLayer(animeId, items);
    guidePageCache.invalidate(animeId);
    return new PublishBlockLayoutResult(placed);
  }

  /**
   * 회차 구성 반영 — 상속에서 직접 설정으로의 전환을 겸한다. 작품 기본 구성은 건드리지 않는다.
   *
   * <p>상속 중이던 회차에 반영하면 그 순간부터 그 회차가 작품 기본을 따르지 않는다. <strong>요청 항목이 비어 있어도 마찬가지다</strong> — 그것은 「작품
   * 기본을 따른다」가 아니라 「이 회차에는 아무 블록도 세우지 않는다」이며, 상속으로 되돌리는 것은 {@link #revertEpisodeToInheritance}다.
   *
   * @param command 그 회차에 세울 블록 전량
   * @return 그 층에 실제로 들어간 블록 수
   * @throws BlockLayoutException 본문 규칙 위반({@code 400}) · 작품이나 회차 부재({@code 404}) · 미생성 블록({@code
   *     409})
   */
  public PublishBlockLayoutResult publishEpisodeBlockLayout(
      long animeId, long episodeId, PublishBlockLayoutCommand command) {
    List<PlacedBlock> items = BlockLayoutRequestValidator.validate(command);
    requireAnime(animeId);
    requireEpisode(animeId, episodeId);
    requireGenerated(animeId, items);
    int placed = layerWriter.replaceEpisodeLayer(episodeId, items);
    guidePageCache.invalidate(animeId);
    return new PublishBlockLayoutResult(placed);
  }

  /**
   * 상속 복귀 — 그 회차의 구성 행을 지운다. 그 순간부터 그 회차가 작품 기본을 따른다.
   *
   * <p>지울 구성이 애초에 없어도 오류가 아니다. 「이미 그 상태다」는 실패가 아니라 아무것도 하지 않음이며, 그래서 이 조작은 몇 번을 눌러도 결과가 같다.
   *
   * @throws BlockLayoutException 작품이 없거나 그 회차가 그 작품에 속하지 않으면({@code 404})
   */
  public void revertEpisodeToInheritance(long animeId, long episodeId) {
    requireAnime(animeId);
    requireEpisode(animeId, episodeId);
    layerWriter.revertEpisodeToInheritance(episodeId);
    guidePageCache.invalidate(animeId);
  }

  /**
   * 아직 만들어지지 않은 블록은 구성에 들어갈 수 없다.
   *
   * <p>화면이 미생성 블록을 잠그지만 그것은 표시일 뿐이라, 잠금을 실제로 지는 것은 이 거절이다.
   *
   * <p>생성 여부는 <strong>작품 축</strong>의 사실이다 — 회차 층 반영도 그 작품의 판정을 그대로 쓴다. 계약 뷰의 행이 경계 회차와 언어로 갈리지만 이
   * 판정은 그것을 가리지 않으므로, 회차마다 다른 답이 나오지 않는다.
   *
   * <p>빈 요청이면 아예 묻지 않는다 — 물어볼 대상이 없는 왕복이고, 그 왕복은 다른 논리 DB로 나간다.
   */
  private void requireGenerated(long animeId, List<PlacedBlock> items) {
    if (items.isEmpty()) {
      return;
    }
    Set<BlockType> generated = generatedBlockReader.generatedBlockTypes(animeId);
    List<String> notGenerated =
        items.stream()
            .map(PlacedBlock::blockType)
            .filter(blockType -> !generated.contains(blockType))
            .map(BlockType::code)
            .toList();
    if (!notGenerated.isEmpty()) {
      throw BlockLayoutException.blockNotGenerated(notGenerated);
    }
  }

  private void requireAnime(long animeId) {
    if (!layerReader.animeExists(animeId)) {
      throw BlockLayoutException.animeNotFound(animeId);
    }
  }

  private void requireEpisode(long animeId, long episodeId) {
    if (!layerReader.episodeBelongsToAnime(animeId, episodeId)) {
      throw BlockLayoutException.episodeNotFound(animeId, episodeId);
    }
  }
}
