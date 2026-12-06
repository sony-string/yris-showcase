package com.yris.admin.chatbot.service;

import com.yris.admin.chatbot.dto.interdomain.query.ChatbotConversationPageQuery;
import com.yris.admin.chatbot.dto.interdomain.query.ChatbotTurnPageQuery;
import com.yris.admin.chatbot.dto.interdomain.result.ChatbotConversationDetailResult;
import com.yris.admin.chatbot.dto.interdomain.result.ChatbotConversationPageResult;
import com.yris.admin.chatbot.dto.interdomain.result.ChatbotConversationPageResult.Conversation;
import com.yris.admin.chatbot.dto.interdomain.result.ChatbotTurnDetailResult;
import com.yris.admin.chatbot.dto.interdomain.result.ChatbotTurnPageResult;
import com.yris.admin.chatbot.dto.interdomain.result.ChatbotTurnPageResult.Owner;
import com.yris.admin.chatbot.dto.interdomain.result.ChatbotTurnPageResult.Turn;
import com.yris.admin.chatbot.exception.ChatbotException;
import com.yris.admin.chatbot.service.ChatbotQueryValidator.ConversationCriteria;
import com.yris.admin.chatbot.service.ChatbotQueryValidator.Period;
import com.yris.admin.chatbot.service.ChatbotQueryValidator.TurnCriteria;
import com.yris.admin.crossdb.chatbot.repository.ChatbotHistoryRepository;
import com.yris.admin.crossdb.chatbot.repository.ChatbotHistoryRepository.ConversationFilter;
import com.yris.admin.crossdb.chatbot.repository.ChatbotHistoryRepository.ConversationRow;
import com.yris.admin.crossdb.chatbot.repository.ChatbotHistoryRepository.TurnDetailRow;
import com.yris.admin.crossdb.chatbot.repository.ChatbotHistoryRepository.TurnFilter;
import com.yris.admin.crossdb.chatbot.repository.ChatbotHistoryRepository.TurnRow;
import com.yris.admin.crossdb.core.repository.AnimeRepository;
import com.yris.admin.crossdb.core.repository.AnimeRepository.DisplayTitleRow;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.OptionalLong;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;

/**
 * 챗봇 기록 조회(SPEC-FDH-356-admin-api) — 턴·대화 목록과 상세.
 *
 * <p>트랜잭션을 열지 않는다. 질의 하나씩이 각자 완결이고, 목록({@code yris_chatbot})과 작품 제목({@code yris_core})이 다른 DB라 묶을 수
 * 없다(SPEC §5). 작품 제목은 응답 직전에 그 묶음의 작품 id로 한 번만 가져온다(ARCH §6 D-4).
 */
@Service
public class ChatbotHistoryService {

  static final String MEMBER = "member";
  static final String VISITOR = "visitor";

  private final ChatbotHistoryRepository chatbotHistoryRepository;
  private final AnimeRepository animeRepository;

  public ChatbotHistoryService(
      ChatbotHistoryRepository chatbotHistoryRepository, AnimeRepository animeRepository) {
    this.chatbotHistoryRepository = chatbotHistoryRepository;
    this.animeRepository = animeRepository;
  }

  /**
   * 턴 목록 한 묶음. 질의 순서: ① 기간이 있으면 id 범위 두 번 ② 목록 {@code size + 1} ③ 작품 제목 일괄(SPEC §5).
   *
   * @throws ChatbotException 파라미터 위반 400, 챗봇 DB 실패 503
   */
  public ChatbotTurnPageResult turns(ChatbotTurnPageQuery query) {
    TurnCriteria criteria = ChatbotQueryValidator.turns(query);
    Long fromId = null;
    Long toId = null;
    Period period = criteria.period();
    if (period.isPresent()) {
      if (period.isEmpty()) {
        return new ChatbotTurnPageResult(List.of(), null);
      }
      // 턴 id가 클수록 접수 시각이 늦거나 같다(ARCH §4 불변식) — 기간이 id 범위 하나로 바뀐다.
      OptionalLong first =
          period.from() == null
              ? OptionalLong.of(1)
              : chatbotHistoryRepository.firstIdFrom(period.from());
      OptionalLong last =
          period.to() == null
              ? OptionalLong.of(Long.MAX_VALUE)
              : chatbotHistoryRepository.lastIdBefore(period.to());
      if (first.isEmpty() || last.isEmpty() || first.getAsLong() > last.getAsLong()) {
        return new ChatbotTurnPageResult(List.of(), null);
      }
      fromId = first.getAsLong();
      toId = last.getAsLong();
    }
    List<TurnRow> rows =
        chatbotHistoryRepository.findTurns(
            new TurnFilter(
                criteria.animeId(),
                criteria.ownerId(),
                criteria.result(),
                fromId,
                toId,
                criteria.cursor(),
                criteria.size() + 1));
    boolean hasMore = rows.size() > criteria.size();
    List<TurnRow> page = hasMore ? rows.subList(0, criteria.size()) : rows;
    Map<Long, String> titles = titlesOf(page.stream().map(TurnRow::animeId).toList());
    return new ChatbotTurnPageResult(
        page.stream().map(row -> turn(row, titles)).toList(),
        hasMore ? String.valueOf(page.getLast().id()) : null);
  }

  /** 턴 상세. 없는 턴은 404 {@code not-found}다. */
  public ChatbotTurnDetailResult turn(String turnId) {
    TurnDetailRow row =
        ChatbotQueryValidator.turnId(turnId)
            .flatMap(chatbotHistoryRepository::findTurn)
            .orElseThrow(() -> ChatbotException.notFound("turn"));
    Map<Long, String> titles = titlesOf(List.of(row.turn().animeId()));
    return new ChatbotTurnDetailResult(
        turn(row.turn(), titles),
        row.answer(),
        row.evidence(),
        row.episodeCutBasis(),
        new ChatbotTurnDetailResult.Tokens(
            row.promptTokens(),
            row.cachedTokens(),
            row.completionTokens(),
            row.reasoningTokens(),
            row.embeddingTokens()),
        row.costUsdMicro(),
        row.firstSentenceMs(),
        row.durationMs(),
        row.traceId(),
        row.model(),
        row.promptVersion());
  }

  /** 대화 목록 한 묶음 — {@code (마지막 턴 시각, id)} 내림차순, 기간은 대화가 이어진 시간과 겹침으로 거른다. */
  public ChatbotConversationPageResult conversations(ChatbotConversationPageQuery query) {
    ConversationCriteria criteria = ChatbotQueryValidator.conversations(query);
    Period period = criteria.period();
    if (period.isEmpty()) {
      return new ChatbotConversationPageResult(List.of(), null);
    }
    List<ConversationRow> rows =
        chatbotHistoryRepository.findConversations(
            new ConversationFilter(
                criteria.animeId(),
                criteria.ownerId(),
                period.from(),
                period.to(),
                criteria.cursor() == null ? null : criteria.cursor().lastTurnAt(),
                criteria.cursor() == null ? null : criteria.cursor().conversationId(),
                criteria.size() + 1));
    boolean hasMore = rows.size() > criteria.size();
    List<ConversationRow> page = hasMore ? rows.subList(0, criteria.size()) : rows;
    Map<Long, String> titles = titlesOf(page.stream().map(ConversationRow::animeId).toList());
    ConversationRow last = page.isEmpty() ? null : page.getLast();
    return new ChatbotConversationPageResult(
        page.stream().map(row -> conversation(row, titles)).toList(),
        hasMore ? ChatbotQueryValidator.conversationCursor(last.lastTurnAt(), last.id()) : null);
  }

  /** 대화 상세 — 턴 전부와 토큰 합·비용 합. 없는 대화는 404 {@code not-found}다. */
  public ChatbotConversationDetailResult conversation(String conversationId) {
    UUID id =
        ChatbotQueryValidator.conversationId(conversationId)
            .orElseThrow(() -> ChatbotException.notFound("conversation"));
    ConversationRow row =
        chatbotHistoryRepository
            .findConversation(id)
            .orElseThrow(() -> ChatbotException.notFound("conversation"));
    List<TurnDetailRow> turns = chatbotHistoryRepository.findConversationTurns(id);
    Set<Long> animeIds =
        turns.stream()
            .map(turn -> turn.turn().animeId())
            .collect(Collectors.toCollection(HashSet::new));
    animeIds.add(row.animeId());
    Map<Long, String> titles = titlesOf(animeIds);
    return new ChatbotConversationDetailResult(
        conversation(row, titles),
        turns.stream().mapToLong(turn -> turn.turn().totalTokens()).sum(),
        turns.stream().mapToLong(TurnDetailRow::costUsdMicro).sum(),
        turns.stream()
            .map(
                turn ->
                    new ChatbotConversationDetailResult.Turn(
                        turn(turn.turn(), titles), turn.answer()))
            .toList());
  }

  /** 작품 id → 표시 제목. {@code yris_core}에 없는(지워진) 작품은 작품 번호 문자열이다 — 제목 식의 마지막 폴백과 같다(SPEC §8). */
  private Map<Long, String> titlesOf(Collection<Long> animeIds) {
    if (animeIds.isEmpty()) {
      return Map.of();
    }
    return animeRepository.findDisplayTitlesByIds(Set.copyOf(animeIds)).stream()
        .collect(Collectors.toMap(DisplayTitleRow::getAnimeId, DisplayTitleRow::getDisplayTitle));
  }

  private static String titleOf(Map<Long, String> titles, long animeId) {
    return titles.getOrDefault(animeId, String.valueOf(animeId));
  }

  private static Turn turn(TurnRow row, Map<Long, String> titles) {
    return new Turn(
        row.id(),
        row.createdAt(),
        row.animeId(),
        titleOf(titles, row.animeId()),
        row.episodeCut(),
        row.question(),
        row.result(),
        owner(row.userUid(), row.visitorId()),
        row.conversationId().toString(),
        row.totalTokens());
  }

  private static Conversation conversation(ConversationRow row, Map<Long, String> titles) {
    return new Conversation(
        row.id().toString(),
        row.title(),
        row.animeId(),
        titleOf(titles, row.animeId()),
        row.createdAt(),
        row.lastTurnAt(),
        row.lastQuestion(),
        row.turnCount(),
        owner(row.userUid(), row.visitorId()));
  }

  /** 소유자는 회원·방문자 둘 중 하나뿐이다(CHECK {@code *_owner_ck}). 식별번호만 낸다(PRD NFR-3). */
  private static Owner owner(UUID userUid, UUID visitorId) {
    return userUid != null
        ? new Owner(MEMBER, userUid.toString())
        : new Owner(VISITOR, visitorId.toString());
  }
}
