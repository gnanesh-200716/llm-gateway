package com.gateway.llmgatewayapi.repository;

import com.gateway.llmgatewayapi.model.RequestLog;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.UUID;

public interface RequestLogRepository extends JpaRepository<RequestLog, UUID> {
}
