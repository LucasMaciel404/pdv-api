package com.lucasmaciel404.pdv_api.repository;

import com.lucasmaciel404.pdv_api.model.OrderItemsModel;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface OrderItemsRepository extends JpaRepository<OrderItemsModel, UUID> {

    List<OrderItemsModel> findAllByOrder_Id(UUID id);

    /** Itens de várias comandas numa consulta (dashboard, sem N+1). */
    List<OrderItemsModel> findAllByOrder_IdIn(java.util.Collection<UUID> orderIds);

    /** Item só é encontrado se o pedido dele pertence ao estabelecimento informado. */
    Optional<OrderItemsModel> findByIdAndOrder_Establishment_Id(
            UUID id,
            UUID establishmentId
    );

    Optional<OrderItemsModel> findByOrderIdAndProductId(
            UUID orderId,
            UUID productId
    );
}
