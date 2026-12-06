package com.yris.cowatch.slacknotify.repository;

import com.yris.cowatch.slacknotify.entity.SlackNotifyConfig;
import org.springframework.data.jpa.repository.JpaRepository;

public interface SlackNotifyConfigRepository extends JpaRepository<SlackNotifyConfig, Short> {}
