package com.yris.admin.character.controller.external;

import static com.yris.admin.testsupport.AdminSessionTestSupport.ACCOUNT_ID;
import static com.yris.admin.testsupport.AdminSessionTestSupport.authenticatedSession;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.Mockito.never;

import com.yris.admin.character.dto.interdomain.command.CancelCharacterDecisionCommand;
import com.yris.admin.character.dto.interdomain.command.EnqueueCharacterDecisionCommand;
import com.yris.admin.character.dto.interdomain.result.CharacterListResult;
import com.yris.admin.character.exception.CharacterException;
import com.yris.admin.character.service.CharacterService;
import com.yris.admin.testsupport.AdminSessionTestSupport;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;

/**
 * 등장인물 탭의 HTTP 경계 — <strong>계약 필드 이름이 그대로 나가는가</strong>와 <strong>본문·세션의 값이 어디로 가는가</strong>.
 *
 * <p>service를 목으로 세운다. 판정(검사·묶기·계약 거절)은 단위 시험과 통합 시험이 보고, 여기서는 그 결과가 정한 이름·형태·상태 코드로 나가는지만 본다.
 */
@WebMvcTest(CharacterController.class)
@Import(AdminSessionTestSupport.class)
class CharacterControllerTest {

  private static final UUID COMMAND_ID = UUID.fromString("1d6c0000-0000-4000-8000-000000000001");

  @Autowired private MockMvcTester mvc;

  @MockitoBean private CharacterService characterService;

  @Nested
  @DisplayName("인물 목록")
  class Characters {

    /** 교정값은 문자열이 아니라 JSON 값으로 나가야 화면이 다시 파싱하지 않는다. */
    @Test
    @DisplayName("응답 필드가 계약 이름으로 실리고 교정값은 JSON 객체다")
    void serializesContractFieldNames() {
      CharacterListResult.Pending pending =
          new CharacterListResult.Pending(
              COMMAND_ID,
              "cast_designate",
              "18:character:emilia",
              null,
              "{\"cast_id\": \"88572\"}",
              "본명 Emilia 행",
              "admin-example",
              Instant.parse("2026-10-27T01:00:00Z"),
              null);
      given(characterService.characters(18L))
          .willReturn(
              new CharacterListResult(
                  true,
                  Instant.parse("2026-10-26T09:00:00Z"),
                  List.of(
                      new CharacterListResult.Row(
                          "18:character:emilia",
                          true,
                          null,
                          "에밀리아",
                          812,
                          List.of(
                              new CharacterListResult.Member(
                                  "18:character:emilia",
                                  List.of(new CharacterListResult.Name("Emilia", 3, false, null)),
                                  "에밀리아",
                                  null,
                                  false,
                                  640,
                                  null)),
                          null,
                          new CharacterListResult.CastMatch("88572", "admin"),
                          List.of("88572", "88573"),
                          new CharacterListResult.Signals(true, false, false, List.of()),
                          new CharacterListResult.Portrait(
                              "88572", "https://cdn.test/a.img", 1, true, false),
                          null,
                          List.of(pending))),
                  List.of(
                      new CharacterListResult.Cast(
                          "88572",
                          "Emilia",
                          "エミリア",
                          "MAIN",
                          List.of("Emilia-tan"),
                          List.of(),
                          "https://cdn.test/a.img",
                          true,
                          true,
                          null,
                          false,
                          List.of()))));

      assertThat(
              mvc.get().uri("/v1/anime/18/characters").session(authenticatedSession()).exchange())
          .hasStatusOk()
          .bodyJson()
          .isStrictlyEqualTo(
              """
              {"castAvailable": true, "observedAt": "2026-10-26T09:00:00Z",
               "characters": [{
                 "rootEntityId": "18:character:emilia", "confident": true, "nameClass": null,
                 "displayKo": "에밀리아", "factCount": 812,
                 "members": [{"entityId": "18:character:emilia",
                              "names": [{"surface": "Emilia", "revealEpisode": 3,
                                         "isRealName": false, "maskOf": null}],
                              "displayKo": "에밀리아", "mergeOrigin": null, "mergeLocked": false,
                              "factCount": 640, "split": null}],
                 "castDesignation": null,
                 "castMatch": {"castId": "88572", "kind": "admin"},
                 "castCandidates": ["88572", "88573"],
                 "signals": {"castUnmatched": true, "castDropped": false, "portraitGap": false,
                             "suspicionReasons": []},
                 "portrait": {"castId": "88572", "url": "https://cdn.test/a.img",
                              "revealEpisode": 1, "overridden": true, "hidden": false},
                 "splitSource": null,
                 "pending": [{"commandId": "1d6c0000-0000-4000-8000-000000000001",
                              "commandType": "cast_designate",
                              "targetEntityId": "18:character:emilia", "castId": null,
                              "correction": {"cast_id": "88572"}, "reason": "본명 Emilia 행",
                              "actorName": "admin-example", "createdAt": "2026-10-27T01:00:00Z",
                              "lastDigestFailure": null}]}],
               "cast": [{"castId": "88572", "nameFull": "Emilia", "nameNative": "エミリア",
                         "role": "MAIN", "altNames": ["Emilia-tan"], "altSpoilerNames": [],
                         "portraitUrl": "https://cdn.test/a.img", "portraitEnabled": true,
                         "identitySuspect": true, "revealFrom": null, "hidden": false,
                         "pending": []}]}
              """);
    }

    /** 케이스 12(SPEC-FDH-355-split)의 모양 — 규칙은 나뉜 구성원에, 출처는 새 인물 행에 선다. */
    @Test
    @DisplayName("나누기 규칙은 구성원의 split, 그 출처는 인물 행의 splitSource로 나간다")
    void serializesSplit() {
      given(characterService.characters(18L))
          .willReturn(
              new CharacterListResult(
                  false,
                  null,
                  List.of(
                      new CharacterListResult.Row(
                          "18:character:satella~14",
                          true,
                          null,
                          null,
                          0,
                          List.of(
                              new CharacterListResult.Member(
                                  "18:character:satella~14", List.of(), null, null, true, 0, null)),
                          null,
                          null,
                          List.of(),
                          new CharacterListResult.Signals(false, false, false, List.of()),
                          null,
                          new CharacterListResult.SplitSource("18:character:satella", 14),
                          List.of()),
                      new CharacterListResult.Row(
                          "18:character:emilia",
                          true,
                          null,
                          null,
                          0,
                          List.of(
                              new CharacterListResult.Member(
                                  "18:character:satella",
                                  List.of(),
                                  null,
                                  "admin",
                                  true,
                                  0,
                                  new CharacterListResult.Split(14, "18:character:satella~14"))),
                          null,
                          null,
                          List.of(),
                          new CharacterListResult.Signals(false, false, false, List.of()),
                          null,
                          null,
                          List.of())),
                  List.of()));

      assertThat(
              mvc.get().uri("/v1/anime/18/characters").session(authenticatedSession()).exchange())
          .hasStatusOk()
          .bodyJson()
          .isLenientlyEqualTo(
              """
              {"characters": [
                {"rootEntityId": "18:character:satella~14",
                 "splitSource": {"entityId": "18:character:satella", "fromEpisode": 14},
                 "members": [{"split": null}]},
                {"rootEntityId": "18:character:emilia", "splitSource": null,
                 "members": [{"entityId": "18:character:satella",
                              "split": {"fromEpisode": 14,
                                        "intoEntityId": "18:character:satella~14"}}]}]}
              """);
    }

    @Test
    @DisplayName("해제류 결정의 교정값은 null로 나간다")
    void serializesAbsentCorrectionAsNull() {
      CharacterListResult.Pending clear =
          new CharacterListResult.Pending(
              COMMAND_ID,
              "portrait_reveal_clear",
              null,
              "88572",
              null,
              "자동으로",
              "admin-example",
              Instant.parse("2026-10-27T01:00:00Z"),
              "ValueError");
      given(characterService.characters(18L))
          .willReturn(
              new CharacterListResult(
                  true,
                  null,
                  List.of(),
                  List.of(
                      new CharacterListResult.Cast(
                          "88572",
                          "Emilia",
                          null,
                          "",
                          List.of(),
                          List.of(),
                          null,
                          false,
                          false,
                          null,
                          false,
                          List.of(clear)))));

      assertThat(
              mvc.get().uri("/v1/anime/18/characters").session(authenticatedSession()).exchange())
          .hasStatusOk()
          .bodyJson()
          .isLenientlyEqualTo(
              """
              {"observedAt": null, "characters": [],
               "cast": [{"pending": [{"correction": null, "castId": "88572",
                                      "lastDigestFailure": "ValueError"}]}]}
              """);
    }
  }

  @Nested
  @DisplayName("결정 적재")
  class Enqueue {

    /** 본문에 행위자를 실어도 계약에 가는 것은 세션 이름이어야 한다 — 그 필드는 모르는 필드로 넘어가 service가 거절한다. */
    @Test
    @DisplayName("200과 명령 번호를 내고, 본문 칸·세션 이름·모르는 필드 이름을 나른다")
    void enqueuesWithSessionActor() {
      given(characterService.enqueue(any())).willReturn(COMMAND_ID);

      assertThat(
              mvc.post()
                  .uri("/v1/anime/18/character-decisions")
                  .session(authenticatedSession())
                  .contentType(MediaType.APPLICATION_JSON)
                  .content(
                      """
                      {"commandType": "entity_merge", "entityId": "18:character:satella",
                       "into": "18:character:emilia", "reason": "1~3화 가명",
                       "actorName": "남의 이름"}""")
                  .exchange())
          .hasStatusOk()
          .bodyJson()
          .isStrictlyEqualTo(
              """
              {"commandId": "1d6c0000-0000-4000-8000-000000000001"}""");

      ArgumentCaptor<EnqueueCharacterDecisionCommand> captor =
          ArgumentCaptor.forClass(EnqueueCharacterDecisionCommand.class);
      then(characterService).should().enqueue(captor.capture());
      EnqueueCharacterDecisionCommand command = captor.getValue();
      assertThat(command.animeId()).isEqualTo(18L);
      assertThat(command.commandType()).isEqualTo("entity_merge");
      assertThat(command.entityId()).isEqualTo("18:character:satella");
      assertThat(command.into()).isEqualTo("18:character:emilia");
      assertThat(command.reason()).isEqualTo("1~3화 가명");
      assertThat(command.actorName()).as("행위자는 세션에서 온다").isEqualTo(ACCOUNT_ID);
      assertThat(command.unknownFields()).containsExactly("actorName");
    }

    @Test
    @DisplayName("초상 결정의 회차·안 보임 칸이 그대로 실린다")
    void carriesPortraitFields() {
      given(characterService.enqueue(any())).willReturn(COMMAND_ID);

      assertThat(
              mvc.post()
                  .uri("/v1/anime/18/character-decisions")
                  .session(authenticatedSession())
                  .contentType(MediaType.APPLICATION_JSON)
                  .content(
                      """
                      {"commandType": "portrait_reveal", "castId": "88572", "hidden": true,
                       "reason": "정체 노출"}""")
                  .exchange())
          .hasStatusOk();

      ArgumentCaptor<EnqueueCharacterDecisionCommand> captor =
          ArgumentCaptor.forClass(EnqueueCharacterDecisionCommand.class);
      then(characterService).should().enqueue(captor.capture());
      assertThat(captor.getValue().castId()).isEqualTo("88572");
      assertThat(captor.getValue().hidden()).isTrue();
      assertThat(captor.getValue().revealFrom()).isNull();
      assertThat(captor.getValue().unknownFields()).isEmpty();
    }

    @Test
    @DisplayName("나누기의 기준 회차 칸이 그대로 실린다")
    void carriesSplitEpisode() {
      given(characterService.enqueue(any())).willReturn(COMMAND_ID);

      assertThat(
              mvc.post()
                  .uri("/v1/anime/18/character-decisions")
                  .session(authenticatedSession())
                  .contentType(MediaType.APPLICATION_JSON)
                  .content(
                      """
                      {"commandType": "entity_split", "entityId": "18:character:satella",
                       "fromEpisode": 14, "reason": "14화부터 마녀"}""")
                  .exchange())
          .hasStatusOk();

      ArgumentCaptor<EnqueueCharacterDecisionCommand> captor =
          ArgumentCaptor.forClass(EnqueueCharacterDecisionCommand.class);
      then(characterService).should().enqueue(captor.capture());
      assertThat(captor.getValue().fromEpisode()).isEqualTo(14);
      assertThat(captor.getValue().unknownFields()).isEmpty();
    }

    /** 대기 중 거절은 화면이 그 줄을 찾아야 하므로 걸린 명령 번호를 확장 속성으로 싣는다. */
    @Test
    @DisplayName("decision-pending은 409와 pendingCommandId 확장 속성으로 나간다")
    void serializesDecisionPending() {
      given(characterService.enqueue(any()))
          .willThrow(CharacterException.decisionPending(COMMAND_ID.toString()));

      assertThat(
              mvc.post()
                  .uri("/v1/anime/18/character-decisions")
                  .session(authenticatedSession())
                  .contentType(MediaType.APPLICATION_JSON)
                  .content(
                      """
                      {"commandType": "cast_designate_clear", "entityId": "18:character:emilia",
                       "reason": "다시"}""")
                  .exchange())
          .hasStatus(HttpStatus.CONFLICT)
          .bodyJson()
          .isLenientlyEqualTo(
              """
              {"type": "decision-pending",
               "pendingCommandId": "1d6c0000-0000-4000-8000-000000000001"}""");
    }
  }

  @Nested
  @DisplayName("결정 취소")
  class Cancel {

    @Test
    @DisplayName("200 빈 바디이고 경로의 작품·명령 번호와 사유·세션 이름을 나른다")
    void cancelsWithReasonAndActor() {
      assertThat(
              mvc.post()
                  .uri("/v1/anime/18/character-decisions/{commandId}/cancel", COMMAND_ID)
                  .session(authenticatedSession())
                  .contentType(MediaType.APPLICATION_JSON)
                  .content(
                      """
                      {"reason": "잘못 고름"}""")
                  .exchange())
          .hasStatusOk()
          .body()
          .isEmpty();

      ArgumentCaptor<CancelCharacterDecisionCommand> captor =
          ArgumentCaptor.forClass(CancelCharacterDecisionCommand.class);
      then(characterService).should().cancel(captor.capture());
      assertThat(captor.getValue())
          .isEqualTo(new CancelCharacterDecisionCommand(18L, COMMAND_ID, "잘못 고름", ACCOUNT_ID));
    }

    @Test
    @DisplayName("명령 번호가 UUID가 아니면 400 invalid-request이고 service를 부르지 않는다")
    void rejectsMalformedCommandId() {
      assertThat(
              mvc.post()
                  .uri("/v1/anime/18/character-decisions/not-a-uuid/cancel")
                  .session(authenticatedSession())
                  .contentType(MediaType.APPLICATION_JSON)
                  .content(
                      """
                      {"reason": "잘못 고름"}""")
                  .exchange())
          .hasStatus(HttpStatus.BAD_REQUEST)
          .bodyJson()
          .extractingPath("$.type")
          .isEqualTo("invalid-request");
      then(characterService).should(never()).cancel(any());
    }
  }
}
