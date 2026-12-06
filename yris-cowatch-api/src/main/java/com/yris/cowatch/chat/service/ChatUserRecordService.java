package com.yris.cowatch.chat.service;

import com.yris.cowatch.chat.dto.interdomain.command.ForgetChatRecordsCommand;
import com.yris.cowatch.chat.dto.interdomain.result.ForgottenChatRecordsResult;
import com.yris.cowatch.chat.repository.ChatUserRecordRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 사용자들의 채팅 기록 정리 — 신고의 번호 끊기와 클린챗 설정 지우기를 한 트랜잭션으로 한다. 같은 번호로 다시 불러도 결과가 같다. */
@Service
public class ChatUserRecordService {

  private final ChatUserRecordRepository records;

  public ChatUserRecordService(ChatUserRecordRepository records) {
    this.records = records;
  }

  @Transactional
  public ForgottenChatRecordsResult forget(ForgetChatRecordsCommand command) {
    if (command.userIds().isEmpty()) {
      return new ForgottenChatRecordsResult(0, 0, 0);
    }
    return new ForgottenChatRecordsResult(
        records.anonymizeReporters(command.userIds()),
        records.anonymizeReported(command.userIds()),
        records.deleteSettings(command.userIds()));
  }
}
