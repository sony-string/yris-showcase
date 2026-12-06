package com.yris.admin.blocklayout.service;

import com.yris.admin.blocklayout.dto.interdomain.query.AdminEpisodeListQuery;
import com.yris.admin.blocklayout.dto.interdomain.result.AdminEpisodePageResult;
import com.yris.admin.blocklayout.dto.interdomain.result.BlockLayoutResult;
import com.yris.admin.blocklayout.dto.interdomain.result.EpisodeBlockLayoutResult;
import com.yris.admin.blocklayout.exception.BlockLayoutException;
import com.yris.admin.blocklayout.service.BlockLayerReader.LayerSnapshot;
import com.yris.admin.crossdb.core.entity.BlockType;
import java.util.Arrays;
import java.util.Optional;
import java.util.Set;
import org.springframework.stereotype.Service;

/**
 * 노출 구성 조회 3종의 진입점 — <strong>확인하고, 두 데이터베이스를 차례로 읽고, 조립한다</strong>.
 *
 * <p>트랜잭션 경계를 직접 열지 않는다. 이 서비스가 하는 일은 조율이고, 실제 읽기는 각자의 논리 DB 경계를 아는 두 reader가 연다 — 구성 조회 한 번이
 * {@code yris_core} 읽기와 {@code yris_guide_gen} 읽기 두 트랜잭션을 차례로 여는 것이 그래서다.
 *
 * <p>응답에 편집본도 검수 상태도 없다 — 편집본은 어드민 화면에 있고, 검수는 구성과 다른 축이다.
 */
@Service
public class BlockLayoutReadService {

  private final BlockLayerReader layerReader;
  private final GeneratedBlockReader generatedBlockReader;

  public BlockLayoutReadService(
      BlockLayerReader layerReader, GeneratedBlockReader generatedBlockReader) {
    this.layerReader = layerReader;
    this.generatedBlockReader = generatedBlockReader;
  }

  /**
   * 작품 기본 구성.
   *
   * <p>한 번도 반영된 적 없는 작품도 10행을 받는다 — 전부 고르지 않은 상태이고 마지막 반영 시각이 비어 있다. 「구성이 없다」와 「아무것도 고르지 않았다」를 응답에서
   * 구분하지 않는 것은 화면이 둘을 같게 그리기 때문이다.
   */
  public BlockLayoutResult readAnimeBlockLayout(long animeId) {
    requireAnime(animeId);
    return assemble(
        layerReader.findAnimeLayer(animeId).orElseGet(LayerSnapshot::empty),
        generatedBlockReader.generatedBlockTypes(animeId));
  }

  /**
   * 회차 구성 — 상속 중이면 작품 기본 구성을 그대로 내린다.
   *
   * <p><strong>어느 층을 읽을지는 코드가 고른다.</strong> 회차 층을 먼저 읽고 <em>결과가 비었을 때만</em> 작품 층을 읽는다. 두 갈래를 한 질의에
   * 담으면 실행 계획이 한쪽을 건너뛰는 형태가 되고, 두 층이 상호 배타라는 규칙이 SQL 안으로 숨는다.
   *
   * <p>갈림의 기준은 <strong>항목 수가 아니라 구성 행의 존재</strong>다 — 항목이 0개인 회차 구성은 상속이 아니라 「아무 블록도 세우지 않는다」다.
   *
   * @return 적용되고 있는 구성과, 그것이 작품 기본에서 온 것인가
   * @throws BlockLayoutException 작품이 없거나 그 회차가 그 작품에 속하지 않으면({@code 404})
   */
  public EpisodeBlockLayoutResult readEpisodeBlockLayout(long animeId, long episodeId) {
    requireAnime(animeId);
    requireEpisode(animeId, episodeId);

    Set<BlockType> generated = generatedBlockReader.generatedBlockTypes(animeId);
    Optional<LayerSnapshot> episodeLayer = layerReader.findEpisodeLayer(episodeId);
    if (episodeLayer.isPresent()) {
      return new EpisodeBlockLayoutResult(false, assemble(episodeLayer.get(), generated));
    }
    return new EpisodeBlockLayoutResult(
        true,
        assemble(layerReader.findAnimeLayer(animeId).orElseGet(LayerSnapshot::empty), generated));
  }

  /**
   * 어드민 회차 목록 한 페이지 — 통산 번호 오름차순.
   *
   * <p>파라미터를 <strong>먼저</strong> 본다. 형식 위반은 어느 작품을 물었든 같은 거절이라, 대상 실존 확인보다 앞에 두는 쪽이 응답이 일관된다.
   *
   * @param query 받은 문자열 그대로의 조회 입력. 생략된 값은 각자의 기본값으로 접힌다
   * @return 이 페이지의 행과 페이지 메타. 통산 번호로 점프하면 <strong>서버가 고른 페이지 번호</strong>가 실려 온다
   * @throws BlockLayoutException 조회 파라미터가 형식·허용 범위를 벗어나거나({@code 400}) 그 작품이 없으면({@code 404})
   */
  public AdminEpisodePageResult listEpisodes(long animeId, AdminEpisodeListQuery query) {
    int page = EpisodeListQueryValidator.page(query.page());
    int size = EpisodeListQueryValidator.size(query.size());
    Integer season = EpisodeListQueryValidator.season(query.season());
    Integer startAbsolute = EpisodeListQueryValidator.startAbsolute(query.startAbsolute());

    requireAnime(animeId);
    return layerReader.listEpisodes(animeId, season, startAbsolute, page, size);
  }

  /**
   * 표준 블록 10종 뼈대에 그 층의 값과 생성 여부를 얹는다.
   *
   * <p>뼈대를 만드는 것은 <strong>열거의 선언 순서</strong>다. 고르지 않은 블록도 자기 줄을 가지므로 화면은 「무엇을 고를 수 있는가」를 서버에 다시 묻지
   * 않는다.
   */
  private static BlockLayoutResult assemble(LayerSnapshot snapshot, Set<BlockType> generated) {
    return new BlockLayoutResult(
        snapshot.publishedAt(),
        Arrays.stream(BlockType.values())
            .map(
                blockType ->
                    new BlockLayoutResult.Block(
                        blockType.code(),
                        generated.contains(blockType),
                        snapshot.orderByBlockType().containsKey(blockType),
                        snapshot.orderByBlockType().get(blockType)))
            .toList());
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
