package com.yris.admin.character.controller.external;

import com.yris.admin.character.dto.api.external.request.CharacterDecisionCancelRequest;
import com.yris.admin.character.dto.api.external.request.CharacterDecisionRequest;
import com.yris.admin.character.dto.api.external.response.CharacterDecisionResponse;
import com.yris.admin.character.dto.api.external.response.CharacterListResponse;
import com.yris.admin.character.dto.interdomain.command.CancelCharacterDecisionCommand;
import com.yris.admin.character.dto.interdomain.command.EnqueueCharacterDecisionCommand;
import com.yris.admin.character.dto.interdomain.result.CharacterListResult;
import com.yris.admin.character.service.CharacterService;
import com.yris.admin.common.security.AuthenticatedAdmin;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 등장인물 탭의 HTTP 경계 — 인물 목록 · 결정 적재 · 결정 취소.
 *
 * <p>행위자 이름은 <strong>세션에서만</strong> 온다({@code @AuthenticatedAdmin}). 본문으로 받으면 누구든 남의 이름으로 계약의 감사 열을
 * 채운다.
 *
 * <p>성공은 200 하나다(팀 규칙 — 201·204로 나누지 않는다). 적재는 새 명령 번호를 바디에 싣고 취소는 빈 바디다. 둘 다 화면이 곧바로 목록을 다시 읽어 «반영
 * 대기»의 붙고 빠짐을 확인한다.
 */
@RestController
@RequestMapping("/v1/anime/{animeId}")
public class CharacterController {

  private final CharacterService characterService;

  public CharacterController(CharacterService characterService) {
    this.characterService = characterService;
  }

  /** 인물 목록 — 전량이다. 쪽 나누기·필터 파라미터가 없다. */
  @GetMapping("/characters")
  public CharacterListResponse characters(@PathVariable long animeId) {
    return toResponse(characterService.characters(animeId));
  }

  /** 결정 적재 — 명령 적재라 <strong>즉시 반영이 아니다</strong>. */
  @PostMapping(path = "/character-decisions", consumes = MediaType.APPLICATION_JSON_VALUE)
  public CharacterDecisionResponse enqueue(
      @PathVariable long animeId,
      @RequestBody CharacterDecisionRequest request,
      @AuthenticatedAdmin String actorName) {
    return new CharacterDecisionResponse(
        characterService.enqueue(
            new EnqueueCharacterDecisionCommand(
                animeId,
                request.commandType(),
                request.entityId(),
                request.into(),
                request.castId(),
                request.revealFrom(),
                request.hidden(),
                request.fromEpisode(),
                request.reason(),
                request.unknownFields() == null ? Set.of() : request.unknownFields().keySet(),
                actorName)));
  }

  /**
   * 반영 대기 결정 취소 — 본문을 선택으로 받는다. 사유가 필수라 본문 없는 요청은 이미 «사유를 안 적은 요청»이고, 그 판정은 service가 해야 카탈로그 슬러그가
   * 응답에 실린다.
   */
  @PostMapping("/character-decisions/{commandId}/cancel")
  public void cancel(
      @PathVariable long animeId,
      @PathVariable UUID commandId,
      @RequestBody(required = false) CharacterDecisionCancelRequest request,
      @AuthenticatedAdmin String actorName) {
    characterService.cancel(
        new CancelCharacterDecisionCommand(
            animeId, commandId, request == null ? null : request.reason(), actorName));
  }

  private static CharacterListResponse toResponse(CharacterListResult result) {
    return new CharacterListResponse(
        result.castAvailable(),
        result.observedAt(),
        result.characters().stream().map(CharacterController::toCharacter).toList(),
        result.cast().stream().map(CharacterController::toCast).toList());
  }

  private static CharacterListResponse.CharacterRow toCharacter(CharacterListResult.Row row) {
    CharacterListResult.Signals signals = row.signals();
    CharacterListResult.Portrait portrait = row.portrait();
    return new CharacterListResponse.CharacterRow(
        row.rootEntityId(),
        row.confident(),
        row.nameClass(),
        row.displayKo(),
        row.factCount(),
        row.members().stream().map(CharacterController::toMember).toList(),
        row.castDesignation(),
        row.castMatch() == null
            ? null
            : new CharacterListResponse.CastMatch(row.castMatch().castId(), row.castMatch().kind()),
        row.castCandidates(),
        new CharacterListResponse.Signals(
            signals.castUnmatched(),
            signals.castDropped(),
            signals.portraitGap(),
            signals.suspicionReasons()),
        portrait == null
            ? null
            : new CharacterListResponse.Portrait(
                portrait.castId(),
                portrait.url(),
                portrait.revealEpisode(),
                portrait.overridden(),
                portrait.hidden()),
        row.splitSource() == null
            ? null
            : new CharacterListResponse.SplitSource(
                row.splitSource().entityId(), row.splitSource().fromEpisode()),
        toPending(row.pending()));
  }

  private static CharacterListResponse.Member toMember(CharacterListResult.Member member) {
    return new CharacterListResponse.Member(
        member.entityId(),
        member.names().stream()
            .map(
                name ->
                    new CharacterListResponse.Name(
                        name.surface(), name.revealEpisode(), name.isRealName(), name.maskOf()))
            .toList(),
        member.displayKo(),
        member.mergeOrigin(),
        member.mergeLocked(),
        member.factCount(),
        member.split() == null
            ? null
            : new CharacterListResponse.Split(
                member.split().fromEpisode(), member.split().intoEntityId()));
  }

  private static CharacterListResponse.CastRow toCast(CharacterListResult.Cast cast) {
    return new CharacterListResponse.CastRow(
        cast.castId(),
        cast.nameFull(),
        cast.nameNative(),
        cast.role(),
        cast.altNames(),
        cast.altSpoilerNames(),
        cast.portraitUrl(),
        cast.portraitEnabled(),
        cast.identitySuspect(),
        cast.revealFrom(),
        cast.hidden(),
        toPending(cast.pending()));
  }

  private static List<CharacterListResponse.Pending> toPending(
      List<CharacterListResult.Pending> pending) {
    return pending.stream()
        .map(
            decision ->
                new CharacterListResponse.Pending(
                    decision.commandId(),
                    decision.commandType(),
                    decision.targetEntityId(),
                    decision.castId(),
                    decision.correction(),
                    decision.reason(),
                    decision.actorName(),
                    decision.createdAt(),
                    decision.lastDigestFailure()))
        .toList();
  }
}
