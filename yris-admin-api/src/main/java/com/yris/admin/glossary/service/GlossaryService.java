package com.yris.admin.glossary.service;

import com.yris.admin.crossdb.guidegen.entity.GlossaryManualTermView;
import com.yris.admin.crossdb.guidegen.entity.GlossaryView;
import com.yris.admin.glossary.dto.interdomain.command.CancelGlossaryCorrectionCommand;
import com.yris.admin.glossary.dto.interdomain.command.CorrectGlossaryDisplayCommand;
import com.yris.admin.glossary.dto.interdomain.command.RegisterManualTermCommand;
import com.yris.admin.glossary.dto.interdomain.command.WithdrawGlossaryEntryCommand;
import com.yris.admin.glossary.dto.interdomain.command.WithdrawManualTermCommand;
import com.yris.admin.glossary.dto.interdomain.result.GlossaryListResult;
import com.yris.admin.glossary.dto.interdomain.result.ManualTermListResult;
import com.yris.admin.glossary.exception.GlossaryException;
import com.yris.admin.glossary.service.GlossaryContractGateway.PendingCorrection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Service;

/**
 * 등재 전량에 <strong>명령 축</strong>을 접어 한 목록으로 조립하고, 쓰기 다섯의 선판정을 진다.
 *
 * <p><strong>필터·검색·쪽 나누기·잔량 계수를 하지 않는다.</strong> 넷이 전부 이미 받은 배열 위의 계산이라 화면이 한 번 받으면 필터 전환이 네트워크 없이
 * 끝난다. 서버가 같은 좁히기를 두 벌로 들면 칩 숫자와 행 수가 어긋날 자리가 생긴다.
 *
 * <p><strong>명령 표면은 그 작품 것을 한 번 읽어 메모리에서 맞춘다.</strong> 행마다 조회하면 전량 응답의 전제가 조용히 깨지고, 대기 여부를 별도 조회로
 * 두면 두 응답의 시점이 어긋나 「목록엔 대기인데 행에는 없음」이 생긴다.
 *
 * <p><strong>부재는 계약을 부르기 전에 404로 갈라 낸다.</strong> 계약도 없는 대상을 거부하지만 그것은 검증 사유의 거절이라 화면에는 「규칙이 갈렸다」로
 * 오고, 그때 화면이 안내할 다음 행동(목록 다시 읽기)을 만들 수 없다.
 */
@Service
public class GlossaryService {

  private final GlossaryContractGateway contractGateway;

  public GlossaryService(GlossaryContractGateway contractGateway) {
    this.contractGateway = contractGateway;
  }

  /**
   * 등재 목록 — <strong>전량</strong>에 행별 소화 대기와 적재한 후 값을 접어 넣는다.
   *
   * <p>등재가 0건이어도 200과 빈 목록이다. 등재가 없는 정상 작품과 없는 작품을 가르지 않는다 — 작품이 실재하는지는 탭바의 제목 조회가 이미 판정한다.
   */
  public GlossaryListResult glossaries(long animeId) {
    List<GlossaryView> rows = contractGateway.findEntries(animeId);
    Map<String, PendingCorrection> pendingByEntity = latestPendingByEntity(animeId);

    return new GlossaryListResult(
        rows.stream().map(row -> toEntry(row, pendingByEntity.get(row.getEntityId()))).toList());
  }

  /** 수기 사전 목록 — 전량이다. 철회분도 실린다. */
  public ManualTermListResult manualTerms(long animeId) {
    return new ManualTermListResult(
        contractGateway.findManualTerms(animeId).stream()
            .map(GlossaryService::toManualTerm)
            .toList());
  }

  /**
   * 표기 교정 명령을 적재한다.
   *
   * <p>미소화 명령이 이미 걸린 등재에서는 거절한다 — 덮으면 어드민이 앞서 적재한 값이 예고 없이 사라진다. 화면이 그 행의 입력을 잠그지만 그것은 표시일 뿐이라, 조회
   * 뒤 상태가 바뀐 경우와 화면을 우회한 호출이 남는다.
   *
   * <p>검사와 적재 사이의 짧은 창에서 다른 어드민이 적재하면 명령이 둘 쌓인다. 잠그지 않는 것은 회수가 <strong>전량 취소</strong>라 다음 회수 한 번으로
   * 풀리기 때문이다.
   *
   * @throws GlossaryException 값이 비면 {@code invalid-request}, 그 등재가 없으면 {@code not-found}, 미소화 명령이
   *     있으면 {@code correction-pending}
   */
  public void correct(CorrectGlossaryDisplayCommand command) {
    String entityId = requireEntityId(command.entityId());
    String displayKo = requireText(command.displayKo(), "displayKo");
    requireEntry(command.animeId(), entityId);

    if (!pendingCorrections(command.animeId(), entityId).isEmpty()) {
      throw GlossaryException.correctionPending(
          "glossary entry %s already has an open correction command".formatted(entityId));
    }
    contractGateway.enqueueGlossaryCorrect(
        command.animeId(), entityId, displayKo, command.actorName());
  }

  /**
   * 그 등재의 미소화 교정 명령 <strong>전량</strong>을 취소한다.
   *
   * <p>하나만 취소하면 나머지가 남아 그 행의 소화 대기가 풀리지 않는다 — 어드민이 요구한 것은 명령 하나의 취소가 아니라 「이 행을 교정 전으로 되돌린다」이다.
   *
   * <p>여러 건을 한 트랜잭션으로 묶지 않는다. 계약 취소가 멱등이라 중간에 실패해도 같은 회수를 다시 부르면 남은 것이 마저 취소된다.
   *
   * @throws GlossaryException 그 등재가 없으면 {@code not-found}, 미소화 명령이 하나도 없으면 {@code command-consumed}
   */
  public void cancelCorrection(CancelGlossaryCorrectionCommand command) {
    String entityId = requireEntityId(command.entityId());
    requireEntry(command.animeId(), entityId);

    List<PendingCorrection> pendings = pendingCorrections(command.animeId(), entityId);
    if (pendings.isEmpty()) {
      throw GlossaryException.commandConsumed(
          "glossary entry %s has no open correction command".formatted(entityId));
    }
    for (PendingCorrection pending : pendings) {
      contractGateway.cancelCorrection(pending.commandId(), command.actorName());
    }
  }

  /**
   * 등재를 철회한다 — 목록에서 사라지지 않고 철회자·시각·사유가 붙는다.
   *
   * <p>이미 철회된 등재를 다시 철회해도 200이다. 계약이 최초 스탬프를 유지한 채 성공을 돌려주므로 서버가 「이미 철회됨」을 따로 가르지 않는다 — 가르면 정합 재수행이
   * 오류가 된다.
   *
   * @throws GlossaryException 사유가 비면 {@code invalid-request}, 그 등재가 없으면 {@code not-found}
   */
  public void withdrawEntry(WithdrawGlossaryEntryCommand command) {
    String entityId = requireEntityId(command.entityId());
    String reason = requireText(command.reason(), "reason");
    requireEntry(command.animeId(), entityId);

    contractGateway.withdrawEntry(command.animeId(), entityId, reason, command.actorName());
  }

  /**
   * 수기 사전에 표면 하나를 등재한다 — <strong>즉시 반영</strong>이다.
   *
   * <p>대상이 없는 것을 오류로 가르지 않는다. 계약이 정규화 표면 기준 upsert라 신규 등재·교정·철회 해제가 모두 이 한 호출이고, 부재 판정을 두면 「고칠 대상이
   * 없다」가 등재를 막는다.
   *
   * @throws GlossaryException 표면이나 표기가 비면 {@code invalid-request}
   */
  public void registerManualTerm(RegisterManualTermCommand command) {
    String surfaceEn = requireText(command.surfaceEn(), "surfaceEn");
    String displayKo = requireText(command.displayKo(), "displayKo");

    contractGateway.registerManualTerm(
        command.animeId(), surfaceEn, displayKo, command.actorName());
  }

  /**
   * 수기 사전 등재를 철회한다 — 행은 남고 철회 스탬프만 붙는다.
   *
   * <p>부재 대조를 <strong>원 표면 정확 일치</strong>로 한다. 화면이 목록 행의 값을 그대로 보내므로 정확 일치로 닿고, 계약의 정규화 규칙을 서버가 옮겨
   * 적으면 두 벌이 되어 조용히 갈린다.
   *
   * @throws GlossaryException 표면이 비면 {@code invalid-request}, 그 등재가 없으면 {@code not-found}
   */
  public void withdrawManualTerm(WithdrawManualTermCommand command) {
    String surfaceEn = requireText(command.surfaceEn(), "surfaceEn");
    if (!contractGateway.hasManualTerm(command.animeId(), surfaceEn)) {
      throw GlossaryException.notFound(
          "manual term %s does not exist for anime %d".formatted(surfaceEn, command.animeId()));
    }
    contractGateway.withdrawManualTerm(
        command.animeId(), surfaceEn, trimToNull(command.reason()), command.actorName());
  }

  /**
   * 등재별 <strong>최신</strong> 미소화 교정 명령.
   *
   * <p>같은 등재에 명령이 둘 이상 쌓일 수 있다(검사와 적재 사이의 경합). 그때 행에 실을 값은 마지막에 적재된 것이다 — 조회가 최근 적재순이므로 먼저 담긴 것이 곧
   * 최신이다.
   */
  private Map<String, PendingCorrection> latestPendingByEntity(long animeId) {
    Map<String, PendingCorrection> latest = new HashMap<>();
    for (PendingCorrection pending : contractGateway.findOpenCorrections(animeId)) {
      latest.putIfAbsent(pending.entityId(), pending);
    }
    return latest;
  }

  /** 그 등재에 걸린 미소화 명령 전량 — 중복 검사와 회수가 같은 조회를 쓴다. */
  private List<PendingCorrection> pendingCorrections(long animeId, String entityId) {
    return contractGateway.findOpenCorrections(animeId).stream()
        .filter(pending -> entityId.equals(pending.entityId()))
        .toList();
  }

  private void requireEntry(long animeId, String entityId) {
    if (!contractGateway.hasEntry(animeId, entityId)) {
      throw GlossaryException.notFound(
          "glossary entry %s does not exist for anime %d".formatted(entityId, animeId));
    }
  }

  /**
   * 경로가 나른 엔티티 식별자.
   *
   * <p>인코딩된 슬래시는 서블릿 컨테이너가 컨트롤러에 닿기 전에 막으므로 여기서 다시 보지 않는다 — 그 검사는 절대 실행되지 않는 코드가 된다.
   */
  private static String requireEntityId(String entityId) {
    return requireText(entityId, "entityId");
  }

  private static String requireText(String value, String field) {
    String trimmed = trimToNull(value);
    if (trimmed == null) {
      throw GlossaryException.invalidRequest("%s must not be blank".formatted(field));
    }
    return trimmed;
  }

  private static String trimToNull(String value) {
    if (value == null) {
      return null;
    }
    String trimmed = value.strip();
    return trimmed.isEmpty() ? null : trimmed;
  }

  private static GlossaryListResult.Entry toEntry(GlossaryView row, PendingCorrection pending) {
    return new GlossaryListResult.Entry(
        row.getEntityId(),
        row.getAnimeId(),
        row.getSurfaceEn(),
        row.getDisplayKo(),
        row.isPerson(),
        row.getProvenance(),
        row.getMatchStage(),
        row.getExposureCount(),
        row.getFirstAppearanceOrdinal(),
        row.getCanonConflict(),
        row.isNeedsReview(),
        row.isWithdrawn(),
        row.getWithdrawnAt(),
        row.getWithdrawnBy(),
        row.getWithdrawReason(),
        superseded(row),
        pending != null,
        pending == null ? null : pending.displayKo());
  }

  /** 옛 표기 목록 — 순서가 곧 이력이라 정렬하지 않는다. 마지막 원소가 직전까지 쓰이던 표기다. */
  private static List<String> superseded(GlossaryView row) {
    String[] values = row.getSupersededDisplayKo();
    return values == null ? List.of() : List.of(values);
  }

  private static ManualTermListResult.ManualTerm toManualTerm(GlossaryManualTermView row) {
    return new ManualTermListResult.ManualTerm(
        row.getAnimeId(),
        row.getSurfaceEn(),
        row.getSurfaceKey(),
        row.getDisplayKo(),
        row.getActorName(),
        row.getCreatedAt(),
        row.getUpdatedAt(),
        row.isWithdrawn(),
        row.getWithdrawnAt(),
        row.getWithdrawnBy(),
        row.getWithdrawReason());
  }
}
