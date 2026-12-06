package com.yris.cowatch.block.controller.external;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.yris.cowatch.block.dto.interdomain.command.BlockUserCommand;
import com.yris.cowatch.block.dto.interdomain.command.UnblockUserCommand;
import com.yris.cowatch.block.dto.interdomain.query.BlockedUsersQuery;
import com.yris.cowatch.block.dto.interdomain.result.BlockedUserProfilesResult;
import com.yris.cowatch.block.dto.interdomain.result.BlockedUserProfilesResult.Profile;
import com.yris.cowatch.block.dto.interdomain.result.BlockedUsersResult;
import com.yris.cowatch.block.service.BlockErrorCode;
import com.yris.cowatch.block.service.BlockException;
import com.yris.cowatch.block.service.BlockService;
import com.yris.cowatch.testsupport.TestTokens;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;

/** 차단 REST 경계 — 응답 모양과 오류 매핑. */
@WebMvcTest(controllers = BlockedUserController.class)
class BlockedUserControllerTest {

  private static final UUID U1 = UUID.fromString("00000000-0000-7000-8000-000000000001");
  private static final UUID U2 = UUID.fromString("00000000-0000-7000-8000-000000000002");

  @Autowired private MockMvcTester mvc;
  @MockitoBean private BlockService blockService;

  @Test
  @DisplayName("목록을 userIds 배열로 주고 캐시를 막는다")
  void returnsList() {
    when(blockService.list(new BlockedUsersQuery(U1)))
        .thenReturn(new BlockedUsersResult(List.of(U2)));

    assertThat(
            mvc.get()
                .uri("/v1/blocked-users")
                .header("Authorization", "Bearer " + TestTokens.access(U1)))
        .hasStatusOk()
        .headers()
        .hasValue("Cache-Control", "no-store");
    assertThat(
            mvc.get()
                .uri("/v1/blocked-users")
                .header("Authorization", "Bearer " + TestTokens.access(U1)))
        .bodyJson()
        .isStrictlyEqualTo("{\"userIds\": [\"%s\"]}".formatted(U2));
  }

  @Test
  @DisplayName("차단은 본문 없는 200이고 모르는 칸이 붙어 와도 무시한다")
  void blocksWithEmptyBody() {
    assertThat(
            put(U2.toString())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"ignored\":true}"))
        .hasStatusOk()
        .body()
        .isEmpty();
    verify(blockService).block(new BlockUserCommand(U1, U2, null));
  }

  @Test
  @DisplayName("본문의 roomId는 차단한 방으로 넘기고, 본문이 없으면 방 없이 넘긴다")
  void passesRoomFromBody() {
    assertThat(
            put(U2.toString())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"roomId\":\"r_00000000000070008000000000000101\"}"))
        .hasStatusOk();
    assertThat(
            mvc.put()
                .uri("/v1/blocked-users/{userId}", U2)
                .header("Authorization", "Bearer " + TestTokens.access(U1)))
        .hasStatusOk();

    verify(blockService).block(new BlockUserCommand(U1, U2, "r_00000000000070008000000000000101"));
    verify(blockService).block(new BlockUserCommand(U1, U2, null));
  }

  @Test
  @DisplayName("거부 사유를 슬러그로 응답한다 — 자기 차단 400, 가득 참 409")
  void mapsRejections() {
    doThrow(new BlockException(BlockErrorCode.SELF))
        .when(blockService)
        .block(new BlockUserCommand(U1, U1, null));
    doThrow(new BlockException(BlockErrorCode.LIST_FULL))
        .when(blockService)
        .block(new BlockUserCommand(U1, U2, null));

    assertThat(put(U1.toString()))
        .hasStatus(HttpStatus.BAD_REQUEST)
        .bodyJson()
        .extractingPath("$.type")
        .isEqualTo("chat-block-self");
    assertThat(put(U2.toString()))
        .hasStatus(HttpStatus.CONFLICT)
        .bodyJson()
        .extractingPath("$.type")
        .isEqualTo("chat-block-list-full");
  }

  @Test
  @DisplayName("대상이 UUID가 아니면 400 invalid-request이고 서비스를 부르지 않는다")
  void rejectsNonUuidTarget() {
    assertThat(put("abc"))
        .hasStatus(HttpStatus.BAD_REQUEST)
        .bodyJson()
        .extractingPath("$.type")
        .isEqualTo("invalid-request");
    verifyNoInteractions(blockService);
  }

  @Test
  @DisplayName("닉네임을 붙인 목록을 items 배열로 주고, 풀지 못한 닉네임은 null로 싣고, 캐시를 막는다")
  void returnsProfiles() {
    when(blockService.listProfiles(new BlockedUsersQuery(U1)))
        .thenReturn(
            new BlockedUserProfilesResult(
                List.of(new Profile(U2, "영표", "000412"), new Profile(U1, null, null))));

    assertThat(authorized(mvc.get().uri("/v1/blocked-users/profiles")))
        .hasStatusOk()
        .headers()
        .hasValue("Cache-Control", "no-store");
    assertThat(authorized(mvc.get().uri("/v1/blocked-users/profiles")))
        .bodyJson()
        .isStrictlyEqualTo(
            """
            {"items": [
              {"userId": "%s", "nickname": "영표", "nicknameCode": "000412"},
              {"userId": "%s", "nickname": null, "nicknameCode": null}
            ]}
            """
                .formatted(U2, U1));
  }

  @Test
  @DisplayName("해제는 본문 없는 200이고 본문이 붙어 와도 무시한다")
  void unblocksWithEmptyBody() {
    assertThat(delete(U2.toString()).content("{\"ignored\":true}")).hasStatusOk().body().isEmpty();
    verify(blockService).unblock(new UnblockUserCommand(U1, U2));
  }

  @Test
  @DisplayName("해제 대상이 UUID가 아니면 400 invalid-request이고 서비스를 부르지 않는다")
  void rejectsNonUuidUnblockTarget() {
    assertThat(delete("abc"))
        .hasStatus(HttpStatus.BAD_REQUEST)
        .bodyJson()
        .extractingPath("$.type")
        .isEqualTo("invalid-request");
    verifyNoInteractions(blockService);
  }

  @Test
  @DisplayName("토큰이 없으면 해제와 닉네임을 붙인 목록도 401 unauthenticated로 응답한다")
  void rejectsMissingTokenOnUnblockAndProfiles() {
    assertThat(mvc.delete().uri("/v1/blocked-users/{userId}", U2))
        .hasStatus(HttpStatus.UNAUTHORIZED)
        .bodyJson()
        .extractingPath("$.type")
        .isEqualTo("unauthenticated");
    assertThat(mvc.get().uri("/v1/blocked-users/profiles"))
        .hasStatus(HttpStatus.UNAUTHORIZED)
        .bodyJson()
        .extractingPath("$.type")
        .isEqualTo("unauthenticated");
  }

  @Test
  @DisplayName("토큰이 없으면 두 경로 모두 401 unauthenticated로 응답한다")
  void rejectsMissingToken() {
    assertThat(mvc.get().uri("/v1/blocked-users"))
        .hasStatus(HttpStatus.UNAUTHORIZED)
        .bodyJson()
        .extractingPath("$.type")
        .isEqualTo("unauthenticated");
    assertThat(mvc.put().uri("/v1/blocked-users/{userId}", U2))
        .hasStatus(HttpStatus.UNAUTHORIZED)
        .bodyJson()
        .extractingPath("$.type")
        .isEqualTo("unauthenticated");
  }

  private MockMvcTester.MockMvcRequestBuilder put(String target) {
    return authorized(mvc.put().uri("/v1/blocked-users/{userId}", target));
  }

  private MockMvcTester.MockMvcRequestBuilder delete(String target) {
    return authorized(mvc.delete().uri("/v1/blocked-users/{userId}", target));
  }

  private static MockMvcTester.MockMvcRequestBuilder authorized(
      MockMvcTester.MockMvcRequestBuilder request) {
    return request.header("Authorization", "Bearer " + TestTokens.access(U1));
  }

  @Test
  @DisplayName("비회원 토큰은 네 경로 모두 403 member-required이고 차단 서비스를 부르지 않는다")
  void rejectsGuestOnEveryPath() {
    String guest = "Bearer " + TestTokens.guestAccess(U1, "졸린고양이", "004213");

    for (MockMvcTester.MockMvcRequestBuilder request :
        List.of(
            mvc.get().uri("/v1/blocked-users"),
            mvc.get().uri("/v1/blocked-users/profiles"),
            mvc.put().uri("/v1/blocked-users/{userId}", U2),
            mvc.delete().uri("/v1/blocked-users/{userId}", U2))) {
      assertThat(request.header("Authorization", guest))
          .hasStatus(HttpStatus.FORBIDDEN)
          .bodyJson()
          .extractingPath("$.type")
          .isEqualTo("member-required");
    }
    verifyNoInteractions(blockService);
  }
}
