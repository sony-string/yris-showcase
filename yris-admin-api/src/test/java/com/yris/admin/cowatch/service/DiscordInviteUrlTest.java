package com.yris.admin.cowatch.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.yris.admin.cowatch.exception.CowatchException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.JsonNodeFactory;

/** 디스코드 초대 링크 본문 검사의 경계(SPEC-FDH-404 §3 · §4 케이스 18·19). HTTP 경계는 {@code CowatchDiscordIT}가 본다. */
class DiscordInviteUrlTest {

  private static final JsonNodeFactory JSON = JsonNodeFactory.instance;
  private static final String CODE_32 = "abcdefghijklmnopqrstuvwxyz012345";

  @ParameterizedTest
  @ValueSource(
      strings = {
        "https://discord.gg/ab",
        "https://discord.gg/" + CODE_32,
        "https://discord.gg/Yris-2026",
        "https://discord.com/invite/abc",
        "https://www.discord.com/invite/abc",
        "https://discord.com/invite/" + CODE_32
      })
  @DisplayName("받는 모양 — discord.gg/코드 · (www.)discord.com/invite/코드, 코드 2·32자 경계")
  void accepts(String url) {
    assertThat(CowatchRequestValidator.discordInviteUrlBody(JSON.stringNode(url))).isEqualTo(url);
  }

  @Test
  @DisplayName("앞뒤 공백은 지워서 적는다")
  void strips() {
    assertThat(
            CowatchRequestValidator.discordInviteUrlBody(
                JSON.stringNode(" \thttps://discord.gg/abc \n")))
        .isEqualTo("https://discord.gg/abc");
  }

  @Test
  @DisplayName("케이스 18 — 빈 문자열·공백뿐·JSON null은 null(링크 없음)")
  void blankIsNull() {
    for (JsonNode node :
        new JsonNode[] {JSON.stringNode(""), JSON.stringNode("   "), JSON.nullNode()}) {
      assertThat(CowatchRequestValidator.discordInviteUrlBody(node)).as(node.toString()).isNull();
    }
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "http://discord.gg/abc",
        "https://evil.com/invite/abc",
        "https://discord.com/abc",
        "https://discord.gg/abc?x=1",
        "https://discord.gg/abc#x",
        "https://discord.gg/abc/",
        "https://discord.gg/a",
        "https://discord.gg/" + CODE_32 + "a",
        "https://discord.gg/ab_c",
        "https://discord.gg/invite/abc",
        "https://discord.gg:443/abc",
        "https://user@discord.gg/abc",
        "https://evil.discord.gg/abc",
        "https://discord.gg.evil.com/abc",
        "https://www.discord.gg/abc",
        "https://cdn.discord.com/invite/abc",
        "https://discord.com/invite/abc/extra",
        "https://discordapp.com/invite/abc",
        "discord.gg/abc",
        "123"
      })
  @DisplayName("케이스 19 — 초대 주소 모양이 아니면 400 inviteUrl must be a Discord invite link")
  void rejectsNonInvite(String url) {
    assertRejected(JSON.stringNode(url), "inviteUrl must be a Discord invite link");
  }

  @Test
  @DisplayName("200자 넘는 주소도 모양에서 걸린다")
  void rejectsTooLong() {
    assertRejected(
        JSON.stringNode("https://discord.gg/" + "a".repeat(200)),
        "inviteUrl must be a Discord invite link");
  }

  @Test
  @DisplayName("문자열·null이 아니거나 키가 없으면 400 inviteUrl must be a string or null")
  void rejectsNonString() {
    assertRejected(JSON.numberNode(123), "inviteUrl must be a string or null");
    assertRejected(JSON.booleanNode(true), "inviteUrl must be a string or null");
    assertRejected(JSON.objectNode(), "inviteUrl must be a string or null");
    assertRejected(null, "inviteUrl must be a string or null");
  }

  private static void assertRejected(JsonNode node, String detail) {
    assertThatThrownBy(() -> CowatchRequestValidator.discordInviteUrlBody(node))
        .as(String.valueOf(node))
        .isInstanceOf(CowatchException.class)
        .hasMessage(detail);
  }
}
