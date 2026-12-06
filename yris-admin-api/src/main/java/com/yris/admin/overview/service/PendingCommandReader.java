package com.yris.admin.overview.service;

import com.yris.admin.common.contract.SourceFactScope;
import com.yris.admin.common.contract.ViewKey;
import com.yris.admin.crossdb.guidegen.entity.AnimeJobProgressView;
import com.yris.admin.crossdb.guidegen.repository.AdminActivityViewRepository;
import com.yris.admin.crossdb.guidegen.repository.AdminActivityViewRepository.PendingCommandRow;
import com.yris.admin.crossdb.guidegen.repository.AnimeJobProgressViewRepository;
import com.yris.admin.overview.dto.interdomain.result.PendingCommandsResult;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

/**
 * 미소화 명령 카드가 계약 뷰를 읽는 자리.
 *
 * <p>영역이 하나인데 조회가 둘인 것은 <strong>카드가 그리는 것이 목록과 버튼</strong>이기 때문이다. 목록이 비어도 버튼은 서야 하고, 그 버튼의 잠금 판정은
 * 명령이 아니라 활성 잡 존재에서 나온다 — 두 사실을 한 응답에 실어야 화면이 두 번 물어보지 않는다.
 *
 * <p>발주 잠금 판정이 이 응답과 실행 이력 양쪽에 실리지만 원천이 하나(활성 잡 존재)라 두 영역이 어긋나지 않는다. 영역 격리 때문에 값을 두 번 싣는 것이지 두 번 세는
 * 것이 아니다.
 *
 * <p>트랜잭션 매니저 이름을 매번 적는다 — 근거는 {@code yris-docs/context/backend/cross-database.md}의 매니저 명시 규칙 참조.
 */
@Service
@Transactional(transactionManager = "guideGenTransactionManager", readOnly = true)
public class PendingCommandReader {

  private final AdminActivityViewRepository adminActivityViewRepository;
  private final AnimeJobProgressViewRepository jobProgressViewRepository;
  private final TargetLabelAssembler targetLabelAssembler;
  private final ObjectMapper objectMapper;

  public PendingCommandReader(
      AdminActivityViewRepository adminActivityViewRepository,
      AnimeJobProgressViewRepository jobProgressViewRepository,
      TargetLabelAssembler targetLabelAssembler,
      ObjectMapper objectMapper) {
    this.adminActivityViewRepository = adminActivityViewRepository;
    this.jobProgressViewRepository = jobProgressViewRepository;
    this.targetLabelAssembler = targetLabelAssembler;
    this.objectMapper = objectMapper;
  }

  /**
   * 미소화 명령 목록과 발주 잠금 판정.
   *
   * @param animeId 대상 작품
   * @param viewKey 좁힐 대상 뷰. {@code null}이면 그 작품의 미소화 명령 전량이다
   */
  public PendingCommandsResult pendingCommands(long animeId, ViewKey viewKey) {
    List<PendingCommandRow> rows =
        viewKey == null
            ? adminActivityViewRepository.findOpenCommands(animeId)
            : adminActivityViewRepository.findOpenCommandsByViewKey(
                animeId,
                viewKey.animeIdText(),
                viewKey.boundaryText(),
                viewKey.lang(),
                viewKey.blockType());

    return new PendingCommandsResult(
        rows.stream().map(this::toItem).toList(), hasActiveJob(animeId));
  }

  /**
   * 큐 대기·실행 중인 잡이 있는가.
   *
   * <p>잡 진행 표면에는 <strong>한 번이라도 잡을 돌린 작품만</strong> 행이 있으므로, 행이 없다는 사실이 곧 «활성 잡 없음»이다.
   */
  private boolean hasActiveJob(long animeId) {
    return jobProgressViewRepository
            .findById(animeId)
            .map(AnimeJobProgressView::getActiveJobCount)
            .orElse(0)
        > 0;
  }

  private PendingCommandsResult.Item toItem(PendingCommandRow row) {
    String targetLabel =
        targetLabelAssembler.assemble(
            new TargetLabelAssembler.LabelSource(
                row.getCommandType(),
                row.getTargetKey(),
                row.getCorrection(),
                row.getGlossaryDisplayKo(),
                row.getGlossarySurfaceEn(),
                row.getSongPlatform()));
    // 사실 좌표는 사실 목록의 대기 표시와 같은 공용 판정으로 읽는다 — 두 화면이 같은 명령을 다른 단위로 부르지 않게 한다.
    PendingCommandsResult.SourceFact sourceFact =
        SourceFactScope.parse(
                objectMapper, row.getCommandType(), row.getTargetKey(), row.getCorrection())
            .map(
                scope ->
                    new PendingCommandsResult.SourceFact(
                        scope.blockType(),
                        scope.foldKey(),
                        scope.episodeOrdinal(),
                        scope.factPath(),
                        scope.itemDigest(),
                        scope.action().wire(),
                        scope.scope().wire()))
            .orElse(null);
    return new PendingCommandsResult.Item(
        row.getCommandId(),
        row.getCommandType(),
        targetLabel,
        row.getCreatedAt(),
        row.getActorName(),
        sourceFact,
        row.getLastDigestFailure() == null
            ? null
            : new PendingCommandsResult.DigestFailure(
                row.getLastDigestFailure(), row.getLastDigestFailedAt()));
  }
}
