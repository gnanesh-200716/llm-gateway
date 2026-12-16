package com.gateway.llmgatewayapi.repository;

import com.gateway.llmgatewayapi.model.Tenant;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.Optional;
import java.util.UUID;

public interface TenantRepository extends JpaRepository<Tenant, UUID> {

    Optional<Tenant> findByApiKeyHash(String apiKeyHash);

    @Modifying
    @Transactional
    @Query("UPDATE Tenant t SET t.currentSpendUsd = t.currentSpendUsd + :cost WHERE t.id = :tenantId")
    void incrementSpend(@Param("tenantId") UUID tenantId, @Param("cost") BigDecimal cost);
}