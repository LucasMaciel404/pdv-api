package com.lucasmaciel404.pdv_api.repository;

import com.lucasmaciel404.pdv_api.model.OrderAuditEventModel;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface OrderAuditEventRepository extends JpaRepository<OrderAuditEventModel, UUID> {

    List<OrderAuditEventModel> findAllByOrder_IdOrderByOccurredAtAsc(UUID orderId);
}
