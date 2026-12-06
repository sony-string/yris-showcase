package com.yris.admin.character.service;

import com.yris.admin.character.dto.interdomain.command.CancelCharacterDecisionCommand;
import com.yris.admin.character.dto.interdomain.command.EnqueueCharacterDecisionCommand;
import com.yris.admin.character.dto.interdomain.result.CharacterListResult;
import com.yris.admin.character.exception.CharacterException;
import com.yris.admin.common.asset.AssetUrlAssembler;
import com.yris.admin.crossdb.guidegen.entity.AdminActivityView;
import com.yris.admin.crossdb.guidegen.repository.ContractFunctionSql;
import java.util.UUID;
import org.springframework.stereotype.Service;

/**
 * 등장인물 탭 — 인물 목록 · 결정 적재 · 결정 취소.
 *
 * <p>결정은 <strong>검수 명령</strong>으로만 넘긴다. 어드민 자기 DB에 쓰는 것이 없어 크로스 DB 순서 규약이 걸리지 않고, 결정이 실제로 반영되는 것은
 * 다음 반영 실행의 소화다. 그래서 적재 응답은 명령 번호뿐이고 화면은 목록을 다시 읽어 «반영 대기»를 본다.
 */
@Service
public class CharacterService {

  private final CharacterContractGateway contractGateway;
  private final AssetUrlAssembler assetUrlAssembler;

  public CharacterService(
      CharacterContractGateway contractGateway, AssetUrlAssembler assetUrlAssembler) {
    this.contractGateway = contractGateway;
    this.assetUrlAssembler = assetUrlAssembler;
  }

  /**
   * 인물 목록 — 인물 행 전량 · 출연 목록 전량 · 행마다 붙은 반영 대기 결정.
   *
   * <p>엔티티가 없는 작품도 200과 빈 목록이다. 작품이 실재하는지는 탭바의 제목 조회가 이미 판정한다.
   */
  public CharacterListResult characters(long animeId) {
    return CharacterListAssembler.assemble(
        contractGateway.snapshot(animeId), assetUrlAssembler::absoluteOrNull);
  }

  /**
   * 결정 하나를 적재하고 명령 번호를 돌려준다. 본문 검사를 통과해야 계약을 부른다.
   *
   * @throws CharacterException 본문 위반·계약의 형태 위반 400 · 대기 중 409 · 계약 거부 409 · 장애 503
   */
  public UUID enqueue(EnqueueCharacterDecisionCommand command) {
    return contractGateway.enqueue(
        CharacterDecisionValidator.validate(command), command.actorName());
  }

  /**
   * 반영 대기 결정 하나를 취소한다.
   *
   * <p><strong>판정을 먼저 하고 부른다.</strong> 다른 작품 것이거나 등장인물 결정이 아닌 명령은 이 경로의 대상이 아니라 없는 것으로 답하고, 이미 반영된
   * 결정은 계약에 닿기 전에 {@code command-consumed}로 가른다 — 화면이 그 코드로 반대 결정을 안내한다. 이미 취소된 명령은 그대로 부른다(계약이 성공을
   * 돌려준다).
   *
   * @throws CharacterException 사유 공백 400 · 없음 404 · 이미 반영됨 409 · 장애 503
   */
  public void cancel(CancelCharacterDecisionCommand command) {
    String reason = CharacterDecisionValidator.reason(command.reason());
    AdminActivityView decision =
        contractGateway
            .findCommand(command.commandId())
            .filter(found -> found.getAnimeId() == command.animeId())
            .filter(
                found ->
                    ContractFunctionSql.CHARACTER_DECISION_TYPES.contains(found.getCommandType()))
            .orElseThrow(
                () ->
                    CharacterException.notFound(
                        "character decision %s does not exist for anime %d"
                            .formatted(command.commandId(), command.animeId())));
    if (AdminActivityView.STATE_FULFILLED.equals(decision.getActivityState())) {
      throw CharacterException.commandConsumed(
          "character decision %s was already applied — enqueue the opposite decision instead"
              .formatted(command.commandId()));
    }
    contractGateway.cancel(command.commandId(), reason, command.actorName());
  }
}
